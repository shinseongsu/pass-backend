package com.pass.strategy.application

import com.pass.core.Market
import com.pass.core.UuidV7
import com.pass.strategy.application.port.BacktestStore
import com.pass.strategy.domain.ParamsInput
import com.pass.strategy.domain.StrategyKind
import com.pass.strategy.domain.backtest.Backtest
import com.pass.strategy.domain.backtest.BarSize
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper

/**
 * The user's backtests (07 A15). Starting checks the strategy like making one, the days and the limits (one open run per
 * user, 30 a day), saves a QUEUED row and hands it to [BacktestRunner]; the screen then reads it until DONE or FAILED.
 * Somebody else's backtest or strategy is 404.
 */
@Service
class BacktestService(
    private val store: BacktestStore,
    private val strategies: StrategyService,
    private val runner: BacktestRunner,
    private val settings: BacktestSettings,
    private val mapper: JsonMapper,
    private val log: StrategyLog,
    private val clock: Clock,
) {
    fun start(userId: String?, request: NewBacktest): BacktestView {
        val user = userId ?: throw StrategyFailure(401, "LOGIN_REQUIRED", "로그인이 필요해요.")
        val saved = request.strategyId?.let { strategies.mine(user, it) }
        val draft = if (saved != null) null else strategies.draft(NewStrategy(null, request.kind, request.environment, request.symbol,
            request.exchangeCode, request.params))
        val kind = saved?.kind ?: draft!!.kind
        val market = saved?.market ?: draft!!.environment.market
        val size = interval(request.interval, kind, market)
        val (from, to) = days(request.from, request.to, size, market)
        if (store.openOf(user) >= settings.maxOpenPerUser) {
            throw StrategyFailure(409, "BACKTEST_RUNNING", "돌리고 있는 백테스트가 끝난 뒤에 다시 해 주세요.")
        }
        val since = LocalDate.now(clock.withZone(SEOUL)).atStartOfDay(SEOUL).toInstant()
        if (store.countSince(user, since) >= settings.maxPerUserDay) {
            throw StrategyFailure(429, "BACKTEST_DAILY_LIMIT", "백테스트는 하루 ${settings.maxPerUserDay}번까지 할 수 있어요.")
        }
        val params = saved?.params ?: mapper.writeValueAsString(request.params ?: ParamsInput())
        val (exchange, symbol) = saved?.let { it.exchange to it.symbol } ?: draft!!.place
        val backtest = store.insert(Backtest(UuidV7.next().toString(), user, saved?.id, saved?.name, kind, market, exchange, symbol, params,
            size.code, from, to))
        store.trim(user, settings.keepPerUser)
        log.info("strategy.backtest.queued", "backtestId" to backtest.id, "userId" to user, "kind" to kind.name, "market" to market.name,
            "symbol" to symbol, "interval" to size.code)
        runner.submit(backtest.id)
        return view(backtest)
    }

    fun get(userId: String?, id: String): BacktestView = view(store.find(id)?.takeIf { it.userId == userId } ?: throw notFound())

    fun list(userId: String?, strategyId: String?): BacktestList {
        val user = userId ?: throw StrategyFailure(401, "LOGIN_REQUIRED", "로그인이 필요해요.")
        return BacktestList(store.ofUser(user, strategyId, settings.listSize).map { view(it, withResult = false) })
    }

    /** 1m only for coin price conditions and rules: KIS paper has no past minute bars, a regular buy runs once a day. */
    private fun interval(code: String?, kind: StrategyKind, market: Market): BarSize {
        val minuteAllowed = market == Market.CRYPTO && kind != StrategyKind.REGULAR_BUY
        val size = if (code == null) (if (minuteAllowed && kind == StrategyKind.RULE) BarSize.MINUTE else BarSize.DAY)
        else BarSize.of(code) ?: invalid("봉 간격은 1d 또는 1m이에요.")
        if (size == BarSize.MINUTE && !minuteAllowed) invalid("1분 봉은 코인의 가격 조건·규칙 전략에서만 돌려 볼 수 있어요.")
        return size
    }

    private fun days(from: LocalDate?, to: LocalDate?, size: BarSize, market: Market): Pair<LocalDate, LocalDate> {
        val today = market.dateOf(clock.instant())
        val longest = if (size == BarSize.MINUTE) 2L else 365L
        val end = to ?: today
        val start = from ?: end.minusDays(longest)
        if (end.isAfter(today)) invalid("끝 날짜는 오늘까지예요.")
        if (start.isAfter(end)) invalid("시작 날짜가 끝 날짜보다 늦어요.")
        if (start.plusDays(longest).isBefore(end)) invalid(if (size == BarSize.MINUTE) "1분 봉은 3일까지 돌려 볼 수 있어요." else "기간은 1년까지예요.")
        return start to end
    }

    @Suppress("UNCHECKED_CAST")
    private fun view(b: Backtest, withResult: Boolean = true): BacktestView {
        val result = b.result?.let { mapper.readValue(it, Map::class.java) as Map<String, Any?> }
        return BacktestView(b.id, b.strategyId, b.strategyName, b.kind.name, b.market.name, b.exchange, b.symbol,
            mapper.readValue(b.params, ParamsInput::class.java), b.interval, b.fromDate, b.toDate, b.status.name, b.errorCode, b.createdAt,
            b.finishedAt, result.takeIf { withResult }, result?.filterKeys { it in SUMMARY })
    }

    private fun notFound() = StrategyFailure(404, "BACKTEST_NOT_FOUND", "백테스트를 찾을 수 없어요.")

    private fun invalid(message: String): Nothing = throw StrategyFailure(400, "INVALID_BACKTEST", message)

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        val SUMMARY = setOf("currency", "initialCash", "finalValue", "returnRate", "maxDrawdownRate", "totalFee", "totalTax", "filledOrders")
    }
}
