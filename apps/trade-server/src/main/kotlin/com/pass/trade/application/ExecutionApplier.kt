package com.pass.trade.application

import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.ExecutionNotice
import com.pass.core.OrderStatus
import com.pass.trade.application.port.ConsumedEvent
import com.pass.trade.application.port.FillNote
import com.pass.trade.application.port.FillStore
import com.pass.trade.application.port.OrderStore
import com.pass.trade.application.port.ProcessedEvents
import com.pass.trade.domain.Cause
import com.pass.trade.domain.OrderStateMachine
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * `broker.execution` → orders (05 7-3). One event = one transaction: `processed_event`, the order (`FOR UPDATE`), the
 * fill (`(order_id, execution_no)` unique), `order_event` and outbox. A fill on SENDING or UNKNOWN proves the order was
 * received. A fill on a closed order changes nothing and asks a person to look (TERMINAL_CONFLICT).
 */
@Service
class ExecutionApplier(
    private val processed: ProcessedEvents,
    private val orders: OrderStore,
    private val fills: FillStore,
    private val writer: OrderWriter,
    private val log: TradeLog,
) {
    @Transactional
    fun apply(group: String, event: ConsumedEvent, payload: BrokerExecutionPayload) {
        if (!processed.firstTime(group, event)) return log.info("execution.duplicate", "eventId" to event.eventId)
        if (payload.origin != "OURS") return
        val orderId = payload.orderId ?: return log.warn("execution.unmatched", "brokerOrderKey" to payload.brokerOrderKey)
        val order = orders.lock(orderId) ?: return log.warn("execution.unmatched", "orderId" to orderId)
        when (payload.noticeType) {
            ExecutionNotice.FILL -> {
                val fillQty = payload.fillQuantity ?: return
                val price = payload.fillPrice ?: return
                val executionNo = payload.executionNo ?: return
                val at = payload.filledAt ?: payload.receivedAt
                if (!fills.addIfNew(order, executionNo, fillQty, price, at)) return log.info("execution.duplicate", "orderId" to orderId)
                if (order.status in OrderStateMachine.terminal) return conflict(order.id, order, "fill")
                val cumulative = payload.cumulativeFilledQuantity.max(order.filledQuantity + fillQty)
                if (cumulative <= order.filledQuantity) return
                writer.step(order, Cause.EXECUTION, FillNote(executionNo, fillQty, price, at)) { fill(cumulative, price, payload.brokerOrderKey) }
                log.info("execution.applied", "orderId" to orderId, "toStatus" to order.status.name)
            }
            ExecutionNotice.CANCEL_ACCEPTED -> when (order.status) {
                OrderStatus.CANCELED -> Unit
                OrderStatus.FILLED, OrderStatus.REJECTED -> conflict(order.id, order, "cancel")
                else -> writer.step(order, Cause.EXECUTION) { cancel(payload.reason ?: "USER_CANCEL") }
            }
            else -> Unit
        }
    }

    private fun conflict(orderId: String, order: com.pass.trade.domain.TradeOrder, what: String) {
        log.error("execution.terminal_conflict", "orderId" to orderId, "status" to order.status.name, "notice" to what)
        writer.step(order, Cause.EXECUTION, attention = "TERMINAL_CONFLICT") { notice() }
    }
}
