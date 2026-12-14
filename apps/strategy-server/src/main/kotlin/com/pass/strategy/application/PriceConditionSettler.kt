package com.pass.strategy.application

import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.RejectKinds
import com.pass.strategy.domain.SignalLog
import com.pass.strategy.domain.StopReasons
import com.pass.strategy.domain.Strategy
import com.pass.strategy.domain.StrategyKind
import com.pass.strategy.domain.StrategyState
import java.time.Clock
import org.springframework.stereotype.Component

/**
 * What a price condition becomes after its order (07 A7 "가격 조건 거부 처리", 사용자 결정 2026-12-13 T-1·T-2), from
 * trade's answer and again from the order event: trade may take an order (CREATED) and refuse it a moment later (risk,
 * tick size), so a taken condition that is refused afterwards is settled again by the same table. Only the latest attempt
 * counts. Any strategy whose order a limit refused is turned off (`LIMIT_REACHED`).
 */
@Component
class PriceConditionSettler(private val strategies: StrategyStore, private val active: ActiveStrategies, private val log: StrategyLog,
                            private val clock: Clock) {
    fun afterAnswer(strategyId: String, result: String?, code: String?) {
        val strategy = strategies.find(strategyId) ?: return
        settle(strategy, RejectKinds.of(result, code), code ?: result ?: "UNKNOWN", fromAnswer = true)
    }

    /** `trade.order-event` of [signal]: REJECTED with [code] after the answer said taken. */
    fun afterEvent(signal: SignalLog, status: String, code: String?) {
        if (status != "REJECTED") return
        val strategy = strategies.find(signal.strategyId) ?: return
        val outcome = RejectKinds.of(status, code)
        if (strategy.kind != StrategyKind.PRICE_CONDITION) {
            if (outcome == RejectKinds.Outcome.LIMIT && strategy.enabled) {
                strategy.turnOff(StopReasons.LIMIT_REACHED)
                save(strategy, code)
            }
            return
        }
        val latest = signal.clientOrderId?.substringAfterLast('-')?.toIntOrNull() == strategy.attempt + 1
        if (!latest || strategy.state != StrategyState.DONE || strategy.stopReason != StopReasons.DONE) return
        settle(strategy, outcome, code ?: status, fromAnswer = false)
    }

    private fun settle(strategy: Strategy, outcome: RejectKinds.Outcome, reason: String, fromAnswer: Boolean) {
        val next = strategy.market.dateOf(clock.instant()).plusDays(1)
        when (outcome) {
            RejectKinds.Outcome.TAKEN -> strategy.finish(StopReasons.DONE)
            RejectKinds.Outcome.LIMIT -> strategy.finish(StopReasons.LIMIT_REACHED, reason)
            RejectKinds.Outcome.FINAL -> strategy.finish(StopReasons.REJECTED, reason)
            RejectKinds.Outcome.PASSING -> when {
                strategy.nextAttempt > RejectKinds.MAX_ATTEMPTS -> strategy.finish(StopReasons.REJECTED, reason)
                fromAnswer -> strategy.retryFrom(next, reason)
                else -> strategy.reopenFrom(next, reason)
            }
        }
        save(strategy, reason)
    }

    private fun save(strategy: Strategy, code: String?) {
        val saved = runCatching { strategies.save(strategy) }.onFailure {
            log.warn("strategy.condition.settle-failed", "strategyId" to strategy.id, "errorClass" to it.javaClass.simpleName)
        }.getOrNull() ?: return
        active.refresh()
        log.info("strategy.condition.settled", "strategyId" to saved.id, "state" to saved.state.name, "stopReason" to saved.stopReason,
            "code" to code, "attempt" to saved.attempt)
    }
}
