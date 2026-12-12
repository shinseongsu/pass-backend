package com.pass.trade.application

import com.pass.trade.application.port.FillNote
import com.pass.trade.application.port.OrderEvents
import com.pass.trade.application.port.OrderStore
import com.pass.trade.domain.Cause
import com.pass.trade.domain.TradeOrder
import com.pass.trade.domain.TransitionRefused
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionTemplate

/**
 * The one way orders change (05 3장): lock the row, apply one step, write `order_event` + outbox, all in one transaction.
 * A step the state machine forbids changes nothing and logs `order.transition.conflict` (late answers lose to newer facts).
 */
@Component
class OrderWriter(
    private val orders: OrderStore,
    private val events: OrderEvents,
    private val transactions: TransactionTemplate,
    private val log: TradeLog,
) {
    fun <T> locked(orderId: String, block: (TradeOrder) -> T): T =
        transactions.execute { block(orders.lock(orderId) ?: error("order $orderId vanished")) }!!

    /** True when the step was applied. Call inside [locked]. */
    fun step(order: TradeOrder, cause: Cause, fill: FillNote? = null, attention: String? = null, change: TradeOrder.() -> Unit): Boolean {
        val from = order.status
        try {
            order.change()
        } catch (refused: TransitionRefused) {
            log.warn("order.transition.conflict", "orderId" to order.id, "fromStatus" to refused.from.name, "toStatus" to refused.to.name,
                "cause" to cause.name)
            return false
        }
        events.record(order, from, cause, fill, attention)
        log.info("order.transition", "orderId" to order.id, "fromStatus" to from.name, "toStatus" to order.status.name,
            "version" to order.version, "cause" to cause.name, "rejectKind" to order.rejectKind, "code" to order.rejectCode)
        return true
    }
}
