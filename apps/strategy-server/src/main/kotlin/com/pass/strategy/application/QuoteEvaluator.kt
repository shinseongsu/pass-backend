package com.pass.strategy.application

import com.pass.core.OrderType
import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.ClientOrderIds
import com.pass.strategy.domain.RejectKinds
import com.pass.strategy.domain.RuleInputs
import com.pass.strategy.domain.RuleJudge
import com.pass.strategy.domain.StopReasons
import com.pass.strategy.domain.StrategyParams
import com.pass.strategy.domain.StrategyState
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.stereotype.Component

/**
 * `market.quote` → judgements (07 A7). Every usable quote goes into the [QuoteBook]; price conditions are judged on each
 * fresh quote, rules when a bar closes. Nothing is judged while the kill switch is on or unknown. Orders are sent on
 * virtual threads ([executor]) so a slow trade answer never holds up the quote stream; one strategy runs once at a time.
 */
@Component
class QuoteEvaluator(
    private val book: QuoteBook,
    private val active: ActiveStrategies,
    private val killSwitch: KillSwitchState,
    private val submitter: OrderSubmitter,
    private val strategies: StrategyStore,
    private val runaway: RunawayGuard,
    private val readiness: StrategyReadiness,
    private val sessions: com.pass.strategy.application.port.MarketSessions,
    private val settings: StrategySettings,
    private val settler: PriceConditionSettler,
    private val jumps: PriceJumpDays,
    private val executor: ExecutorService,
    private val log: StrategyLog,
    private val clock: Clock,
) {
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val rested = ConcurrentHashMap.newKeySet<String>()

    fun onQuotes(quotes: List<LiveQuote>) {
        val closed = quotes.filter { book.offer(it) }.map { it.market to it.symbol }.toSet()
        if (killSwitch.blocks() || !readiness.ready) return
        val now = clock.instant()
        quotes.forEach { quote ->
            val fresh = book.fresh(quote.market, quote.symbol, now) ?: return@forEach
            active.on(quote.market, quote.symbol).forEach { armed ->
                when (val params = armed.params) {
                    is StrategyParams.PriceCondition -> if (armed.strategy.state == StrategyState.ACTIVE && !jumps.holds(armed.strategy, now)) {
                        if (params.expiresAt?.isBefore(now) == true) launch(armed.strategy.id) { submitter.stop(armed.strategy.id, StopReasons.EXPIRED) }
                        else if (params.hit(fresh.price) && due(armed, now)) launch(armed.strategy.id) { firePriceCondition(armed, params, fresh) }
                    }
                    is StrategyParams.Rule -> {
                        val jump = jumps.today(armed.strategy.market, armed.strategy.symbol, now)
                        if (jump != null) rest(armed, jump, fresh)
                        else if ((quote.market to quote.symbol) in closed) judgeRule(armed, params, fresh)
                    }
                    is StrategyParams.RegularBuy -> Unit
                }
            }
        }
    }

    /**
     * 07 A7 권리락일: no rule judgement on the first new-price day, and the old bars go (averages restart from new prices).
     * One SKIP line per strategy and day (실제 실행 2026-12-14: one a minute filled the run history all day).
     */
    private fun rest(armed: Armed, actionType: String, quote: LiveQuote) {
        book.reset(quote.market, quote.symbol)
        val day = "${armed.strategy.id}:${armed.strategy.market.dateOf(clock.instant())}"
        if (!rested.add(day)) return
        if (rested.size > 10_000) rested.clear()
        launch(armed.strategy.id) { submitter.skip(armed.strategy, "CORPORATE_ACTION", quoteInputs(quote) + ("actionType" to actionType), quote.tradedAt) }
    }

    private fun judgeRule(armed: Armed, rule: StrategyParams.Rule, quote: LiveQuote) {
        val id = armed.strategy.id
        val closes = book.closes(quote.market, quote.symbol)
        val matched = RuleJudge.matches(rule, RuleInputs(closes, quote.changeRate)) ?: return
        if (!active.fire(id, matched, clock.instant(), rule.cooldownMinutes)) return
        launch(id) {
            val inputs = quoteInputs(quote) + RuleJudge.averages(rule, closes) + ("bars" to closes.size)
            if (!allowed(armed, inputs, quote)) return@launch
            val account = submitter.account(armed.strategy, inputs, quote.tradedAt) ?: return@launch
            submitter.send(armed.strategy, "RULE_MATCHED", OrderPlan(rule.side, OrderType.MARKET, rule.size.quantity, null, rule.size.amount),
                account, inputs, quote.tradedAt, ClientOrderIds::rule)
        }
    }

    /** 07 A7 "한 번만 나가게": ACTIVE → TRIGGERED at the version read; only the one that moved it sends. */
    private fun firePriceCondition(armed: Armed, params: StrategyParams.PriceCondition, quote: LiveQuote) {
        val inputs = quoteInputs(quote) + ("triggerPrice" to params.triggerPrice.toPlainString())
        val account = submitter.account(armed.strategy, inputs, quote.tradedAt) ?: return
        val strategy = strategies.find(armed.strategy.id) ?: return
        if (!strategy.trigger()) return
        val triggered = try { strategies.save(strategy) } catch (_: ObjectOptimisticLockingFailureException) { return }
        log.info("strategy.condition.triggered", "strategyId" to triggered.id, "userId" to triggered.userId, "symbol" to triggered.symbol)
        if (!allowed(armed, inputs, quote)) {
            triggered.rearm()
            strategies.save(triggered)
            return
        }
        val attempt = triggered.nextAttempt
        val signal = submitter.send(triggered, "CONDITION_HIT", OrderPlan(params.side, params.orderType, params.size.quantity, params.orderPrice,
            params.size.amount), account, inputs + ("attempt" to attempt), quote.tradedAt) { ClientOrderIds.priceCondition(triggered.id, attempt) }
        settler.afterAnswer(triggered.id, signal.orderResult, signal.rejectCode)
    }

    /**
     * T-1: a stock price condition fires only in the regular session (a quote after hours would be refused MARKET_CLOSED),
     * and a retried one not before its retry day.
     */
    private fun due(armed: Armed, now: java.time.Instant): Boolean {
        val strategy = armed.strategy
        if (strategy.retryOn?.isAfter(strategy.market.dateOf(now)) == true) return false
        return strategy.market.continuous || !settings.priceConditionRequireSession || sessions.regularOpen(strategy.market) == true
    }

    private fun allowed(armed: Armed, inputs: Map<String, Any?>, quote: LiveQuote): Boolean =
        when (runaway.check(armed.strategy.id, armed.strategy.userId, clock.instant())) {
            RunawayGuard.Verdict.OK -> true
            RunawayGuard.Verdict.USER_RATE_LIMITED -> { submitter.skip(armed.strategy, "RATE_LIMITED", inputs, quote.tradedAt); false }
            RunawayGuard.Verdict.STRATEGY_RUNAWAY -> { submitter.stop(armed.strategy.id, StopReasons.RUNAWAY); false }
        }

    private fun launch(strategyId: String, work: () -> Unit) {
        if (!running.add(strategyId)) return
        executor.execute {
            try {
                work()
            } catch (failure: RuntimeException) {
                log.warn("strategy.judge.failed", "strategyId" to strategyId, "errorClass" to failure.javaClass.simpleName)
            } finally {
                running.remove(strategyId)
            }
        }
    }
}

/** Judging starts only after the restart recovery (07 A10). */
@Component
class StrategyReadiness {
    @Volatile var ready: Boolean = false
        protected set

    fun markReady() { ready = true }
}
