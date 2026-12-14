package com.pass.strategy.application

import com.pass.core.Market
import com.pass.strategy.application.port.AccountTerms
import com.pass.strategy.application.port.BacktestStore
import com.pass.strategy.application.port.BarSeries
import com.pass.strategy.application.port.BarsUnavailable
import com.pass.strategy.application.port.HistoricalBars
import com.pass.strategy.application.port.InstrumentTypes
import com.pass.strategy.domain.ParamsInput
import com.pass.strategy.domain.StrategyParams
import com.pass.strategy.domain.backtest.Backtest
import com.pass.strategy.domain.backtest.BacktestEngine
import com.pass.strategy.domain.backtest.BarSize
import io.micrometer.core.instrument.MeterRegistry
import java.time.Clock
import java.util.concurrent.ExecutorService
import java.util.concurrent.Semaphore
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/**
 * Runs backtests inside this server on virtual threads (07 A15-5): at most [BacktestSettings.maxRunning] at once, the rest
 * wait as QUEUED. A run reads the bars (warm-up days first for rules), the account terms of the instrument's type, runs
 * [BacktestEngine] and stores the result. No Temporal: seconds of work, nothing to resume; a restart fails what was open.
 */
@Component
class BacktestRunner(
    private val store: BacktestStore,
    private val bars: HistoricalBars,
    private val terms: AccountTerms,
    private val types: InstrumentTypes,
    private val executor: ExecutorService,
    private val mapper: JsonMapper,
    private val log: StrategyLog,
    private val clock: Clock,
    private val meters: MeterRegistry,
    settings: BacktestSettings,
) {
    private val permits = Semaphore(settings.maxRunning)

    fun submit(id: String) {
        executor.execute {
            permits.acquire()
            try { run(id) } finally { permits.release() }
        }
    }

    fun run(id: String) {
        val backtest = store.find(id)?.takeIf { it.open } ?: return
        backtest.start()
        store.save(backtest)
        val started = System.nanoTime()
        log.info("strategy.backtest.started", "backtestId" to id, "userId" to backtest.userId, "symbol" to backtest.symbol, "interval" to backtest.interval)
        val code = try {
            val params = StrategyParams.of(backtest.kind, backtest.market, mapper.readValue(backtest.params, ParamsInput::class.java))
            val (series, start) = series(backtest, params)
            if (series.bars.size <= start) throw BarsUnavailable("NO_BARS")
            val type = if (backtest.market == Market.CRYPTO) null else runCatching { types.typeOf(backtest.exchange, backtest.symbol) }.getOrNull()
            val accountTerms = try { terms.terms(backtest.market, type) } catch (_: RuntimeException) { throw BarsUnavailable("TERMS_UNAVAILABLE") }
            val outcome = BacktestEngine(backtest.market, BarSize.of(backtest.interval)!!, accountTerms).run(params, series.bars, start)
            backtest.finish(mapper.writeValueAsString(BacktestResults.of(outcome, series, backtest.interval, type, accountTerms)), clock.instant())
            store.save(backtest)
            log.info("strategy.backtest.finished", "backtestId" to id, "userId" to backtest.userId, "bars" to outcome.bars,
                "orders" to outcome.orders.size, "durationMs" to (System.nanoTime() - started) / 1_000_000)
            "DONE"
        } catch (failure: BarsUnavailable) {
            failed(backtest, failure.code)
        } catch (failure: RuntimeException) {
            log.warn("strategy.backtest.error", "backtestId" to id, "errorClass" to failure.javaClass.simpleName)
            failed(backtest, "INTERNAL_ERROR")
        }
        meters.counter("pass.strategy.backtests", "result", code).increment()
    }

    /** Rules get warm-up bars before the start day (A15-3) in their own call, so each call stays inside the source's range. */
    private fun series(backtest: Backtest, params: StrategyParams): Pair<BarSeries, Int> {
        val symbol = QuoteSymbols.lease(backtest.market, backtest.exchange, backtest.symbol)
        val main = bars.bars(backtest.userId, backtest.market, symbol, backtest.interval, backtest.fromDate, backtest.toDate)
        if (params !is StrategyParams.Rule) return main to 0
        val days = if (backtest.interval == BarSize.MINUTE.code) 1L else params.barsNeeded * 2L + 10
        val warm = runCatching {
            bars.bars(backtest.userId, backtest.market, symbol, backtest.interval, backtest.fromDate.minusDays(days), backtest.fromDate.minusDays(1))
        }.map { it.bars }.getOrDefault(emptyList())
        val earlier = warm.filter { it.openAt.isBefore(main.bars.firstOrNull()?.openAt ?: it.openAt.plusSeconds(1)) }
        return main.copy(bars = earlier + main.bars) to earlier.size
    }

    private fun failed(backtest: Backtest, code: String): String {
        store.find(backtest.id)?.let { it.fail(code, clock.instant()); store.save(it) }
        log.warn("strategy.backtest.failed", "backtestId" to backtest.id, "userId" to backtest.userId, "errorCode" to code)
        return "FAILED"
    }
}
