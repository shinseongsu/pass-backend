package com.pass.strategy.application

import com.pass.contracts.event.TradeOrderPayload
import com.pass.contracts.internal.trade.StrategySources
import com.pass.contracts.internal.trade.StrategyOrderRequest
import com.pass.strategy.application.port.SignalStore
import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.StrategyState
import java.time.Clock
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** `trade.order-event` → the signal's order columns (07 A7). Only `source=strategy:*`; older versions are dropped. */
@Component
class OrderEventApplier(private val signals: SignalStore, private val settler: PriceConditionSettler, private val log: StrategyLog) {
    fun apply(order: TradeOrderPayload, version: Long) {
        if (!order.source.startsWith(StrategySources.PREFIX)) return
        val signal = signals.byClientOrderId(order.clientOrderId) ?: return
        if (signal.follow(order.orderId, order.status, order.rejectCode, version)) {
            signals.save(signal)
            log.info("strategy.order.event", "strategyId" to signal.strategyId, "clientOrderId" to order.clientOrderId, "result" to order.status)
            settler.afterEvent(signal, order.status, order.rejectCode) // T-1·T-2: a refusal after "taken" is settled again
        }
    }
}

/**
 * Start-up recovery (07 A10): a signal saved but not answered is sent again with the same request (trade answers the
 * stored order if it had one) when it is younger than `resend-within`, otherwise marked UNKNOWN — never a late order.
 * A price condition left TRIGGERED without its signal goes back to ACTIVE; with its signal it is DONE.
 */
@Component
class RecoveryService(
    private val signals: SignalStore,
    private val strategies: StrategyStore,
    private val submitter: OrderSubmitter,
    private val settings: StrategySettings,
    private val mapper: JsonMapper,
    private val log: StrategyLog,
    private val clock: Clock,
) {
    fun recover() {
        val now = clock.instant()
        signals.unanswered().forEach { signal ->
            val order = runCatching { mapper.readTree(signal.inputs).get("order")?.let { mapper.treeToValue(it, StrategyOrderRequest::class.java) } }.getOrNull()
            if (order != null && signal.createdAt.plus(settings.resendWithin).isAfter(now)) {
                submitter.deliver(signal.userId, signal, order)
            } else {
                signals.answer(signal.id, null, "UNKNOWN", null)
            }
            log.info("strategy.recovery.signal", "strategyId" to signal.strategyId, "clientOrderId" to signal.clientOrderId, "result" to signal.orderResult)
        }
        strategies.enabled().filter { it.state == StrategyState.TRIGGERED }.forEach { strategy ->
            val coid = com.pass.strategy.domain.ClientOrderIds.priceCondition(strategy.id, strategy.nextAttempt)
            if (signals.byClientOrderId(coid) != null) strategy.finish() else strategy.rearm()
            strategies.save(strategy)
            log.info("strategy.recovery.condition", "strategyId" to strategy.id, "state" to strategy.state.name)
        }
    }
}
