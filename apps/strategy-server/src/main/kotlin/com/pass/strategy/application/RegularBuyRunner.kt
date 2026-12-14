package com.pass.strategy.application

import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.strategy.application.port.MarketSessions
import com.pass.strategy.application.port.SignalStore
import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.ClientOrderIds
import com.pass.strategy.domain.StrategyKind
import com.pass.strategy.domain.StrategyParams
import java.time.Clock
import org.springframework.stereotype.Component

/**
 * 정기 매수 one run (07 A9), called by the Temporal workflow's activity for each due strategy. A due date the market is
 * closed stays due (NEXT_TRADING_DAY); the run that orders (or skips for good) moves [Strategy.nextRunOn] past today.
 * `rb-<id>-<due date>` makes a second run of the same day the same order at trade (하루 한 번, 사용자 결정 E-11).
 * Answers: ORDERED, SKIPPED (recorded, moved on), and the "try again later" ones NO_QUOTE, KILL_SWITCH, CLOSED.
 */
@Component
class RegularBuyRunner(
    private val strategies: StrategyStore,
    private val signals: SignalStore,
    private val sessions: MarketSessions,
    private val book: QuoteBook,
    private val killSwitch: KillSwitchState,
    private val submitter: OrderSubmitter,
    private val runaway: RunawayGuard,
    private val settings: StrategySettings,
    private val service: StrategyService,
    private val log: StrategyLog,
    private val clock: Clock,
) {
    fun due(market: Market): List<String> = strategies.dueRegularBuys(market, market.dateOf(clock.instant())).map { it.id }

    fun runOne(strategyId: String): String {
        val strategy = strategies.find(strategyId) ?: return "GONE"
        if (!strategy.enabled || strategy.kind != StrategyKind.REGULAR_BUY) return "OFF"
        val now = clock.instant()
        val today = strategy.market.dateOf(now)
        val due = strategy.nextRunOn ?: today
        if (due.isAfter(today)) return "NOT_DUE"
        if (killSwitch.blocks()) return "KILL_SWITCH"
        // T-7: unknown (instrument did not answer) is tried again within the run; only a known closed day waits.
        if (settings.regularBuyRequireSession) when (sessions.regularOpen(strategy.market)) {
            true -> Unit
            false -> return "CLOSED"
            null -> return "UNKNOWN_SESSION"
        }
        val params = service.params(strategy) as StrategyParams.RegularBuy
        val coid = ClientOrderIds.regularBuy(strategy.id, due)
        val result = if (signals.byClientOrderId(coid) != null) "ALREADY" else order(strategy, params, coid) ?: return "NO_QUOTE"
        if (result == "RATE_LIMITED") return result // T-7: the user's minute was full; the due date stays for the next round
        strategies.find(strategy.id)?.let { fresh ->
            fresh.nextRunOn = params.schedule.nextOn(today.plusDays(1))
            strategies.save(fresh)
        }
        log.info("strategy.regular-buy.run", "strategyId" to strategy.id, "userId" to strategy.userId, "result" to result,
            "clientOrderId" to coid, "symbol" to strategy.symbol)
        return result
    }

    /** Null = no fresh quote yet (try again within the session); otherwise what was recorded. */
    private fun order(strategy: com.pass.strategy.domain.Strategy, params: StrategyParams.RegularBuy, coid: String): String? {
        val quote = book.fresh(strategy.market.name, strategy.symbol, clock.instant())
        val crypto = strategy.market == Market.CRYPTO
        if (quote == null && !crypto) return null
        val inputs = quoteInputs(quote) + ("amount" to params.amount.toPlainString())
        // Stocks: whole shares the amount buys at the last price (사용자 결정 E-11 "수량 = 금액 ÷ 가격, 내림"). Coins: the amount.
        val quantity = if (crypto) null else params.sharesAt(quote!!.price)
        if (quantity != null && quantity.signum() == 0) {
            submitter.skip(strategy, "QUANTITY_ZERO", inputs, quote?.tradedAt)
            return "SKIPPED"
        }
        when (runaway.check(strategy.id, strategy.userId, clock.instant())) {
            RunawayGuard.Verdict.OK -> Unit
            else -> { submitter.skip(strategy, "RATE_LIMITED", inputs, quote?.tradedAt); return "RATE_LIMITED" }
        }
        val account = submitter.account(strategy, inputs, quote?.tradedAt) ?: return "SKIPPED"
        submitter.send(strategy, "REGULAR_BUY", OrderPlan(Side.BUY, OrderType.MARKET, quantity, null, if (crypto) params.amount else null),
            account, inputs, quote?.tradedAt) { coid }
        return "ORDERED"
    }
}
