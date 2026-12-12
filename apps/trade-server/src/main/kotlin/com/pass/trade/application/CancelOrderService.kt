package com.pass.trade.application

import com.pass.core.OrderStatus
import com.pass.trade.application.port.BrokerAnswer
import com.pass.trade.application.port.BrokerGateway
import com.pass.trade.application.port.OrderStore
import com.pass.trade.domain.Cause
import com.pass.trade.domain.TradeOrder
import org.springframework.stereotype.Service

/**
 * Cancel and look up (05 6-5, 6-1). Cancel skips risk (it lowers risk, works during a risk outage) but keeps the
 * environment gate. Virtual accounts first version: no separate CANCEL order row — broker-virtual's cancel gives the same
 * answer however often it is asked, so a double click cannot cancel twice. The order becomes CANCELED when broker-virtual
 * confirms; the `broker.execution` cancel notice that follows changes nothing more.
 */
@Service
class CancelOrderService(
    private val orders: OrderStore,
    private val writer: OrderWriter,
    private val broker: BrokerGateway,
    private val readiness: TradeReadiness,
    private val log: TradeLog,
) {
    fun find(userId: String?, orderId: String): OrderView = OrderView.of(owned(userId, orderId))

    fun cancel(userId: String?, orderId: String): OrderView {
        readiness.require()
        val order = owned(userId, orderId)
        OrderRules.environment(order.environment)
        if (order.status != OrderStatus.ACCEPTED && order.status != OrderStatus.PARTIALLY_FILLED) {
            throw TradeFailure(409, "INVALID_STATE", "취소할 수 없는 주문 상태입니다.")
        }
        val answer = broker.cancel(order)
        log.info("order.cancel.result", "orderId" to orderId, "resultClass" to answer.javaClass.simpleName)
        when (answer) {
            is BrokerAnswer.Accepted -> writer.locked(orderId) { locked ->
                if (locked.status == OrderStatus.ACCEPTED || locked.status == OrderStatus.PARTIALLY_FILLED) {
                    writer.step(locked, Cause.BROKER_RESPONSE) { cancel("USER_CANCEL") }
                }
            }
            is BrokerAnswer.Rejected -> Unit // already filled or closed at broker-virtual: the order shows what it is now
            else -> throw TradeFailure(503, "CANCEL_RESULT_UNKNOWN", "취소 결과를 확인하지 못했습니다. 잠시 후 주문 상태를 다시 확인해 주세요.")
        }
        return OrderView.of(orders.find(orderId)!!)
    }

    /** Another user's order reads as missing (09 6.3), never as forbidden. */
    private fun owned(userId: String?, orderId: String): TradeOrder =
        orders.find(orderId)?.takeIf { it.userId == userId } ?: throw TradeFailure(404, "ORDER_NOT_FOUND", "주문을 찾을 수 없습니다.")
}
