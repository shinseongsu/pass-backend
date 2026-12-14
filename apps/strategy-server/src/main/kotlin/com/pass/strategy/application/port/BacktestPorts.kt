package com.pass.strategy.application.port

import com.pass.core.Market
import com.pass.strategy.domain.backtest.Backtest
import com.pass.strategy.domain.backtest.BacktestBar
import java.time.Instant
import java.time.LocalDate

interface BacktestStore {
    fun insert(backtest: Backtest): Backtest
    fun save(backtest: Backtest): Backtest
    fun find(id: String): Backtest?
    fun ofUser(userId: String, strategyId: String?, limit: Int): List<Backtest>
    /** QUEUED or RUNNING of the user (07 A15-5: one at a time). */
    fun openOf(userId: String): Int
    fun countSince(userId: String, since: Instant): Int
    /** Drops the user's finished runs beyond the newest [keep]. */
    fun trim(userId: String, keep: Int)
    /** At start-up: every QUEUED or RUNNING run failed with [code] (the server stopped under it). */
    fun failOpen(code: String, at: Instant): Int
}

/** Past bars from a source allowed for the user's own calculations (market `GET /internal/v1/market/bars`, signed as the user). */
data class BarSeries(val source: String, val attribution: String, val visibility: String, val currency: String, val bars: List<BacktestBar>)

interface HistoricalBars {
    /** [symbol] as market wants it (`005930`, `NAS.AAPL`, `KRW-BTC`). Throws [BarsUnavailable]. */
    fun bars(userId: String, market: Market, symbol: String, interval: String, from: LocalDate, to: LocalDate): BarSeries
}

/** [code]: NO_BARS, SYMBOL_NOT_FOUND, BARS_UNAVAILABLE. */
class BarsUnavailable(val code: String) : RuntimeException(code, null, false, false)

/** broker-virtual's account terms (09 14장, B3·B5): opening cash, fees per market and type, buffer, smallest order. */
interface AccountTerms {
    /** Throws when broker-virtual does not answer. [type]: the instrument type (STOCK, ETF, ETN), null = the market default. */
    fun terms(market: Market, type: String?): com.pass.strategy.domain.backtest.BacktestTerms
}

/** instrument's order-rules `type` (STOCK, ETF, ETN …); null when unknown. */
fun interface InstrumentTypes {
    fun typeOf(exchange: String, symbol: String): String?
}
