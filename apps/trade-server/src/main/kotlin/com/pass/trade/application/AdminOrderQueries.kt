package com.pass.trade.application

import com.pass.core.OrderStatus
import com.pass.trade.application.port.OrderStore
import com.pass.trade.domain.TradeOrder
import java.time.Clock
import java.time.Duration
import org.springframework.stereotype.Service

/** One UNKNOWN order for operators. No account numbers; IDs only. [unknownSince] = its last change (SENDING → UNKNOWN). */
data class UnknownOrderView(
    val orderId: String, val userId: String, val accountId: String, val environment: String, val symbol: String, val side: String,
    val orderType: String, val quantity: String, val sendAttempts: Int, val unknownSince: String, val minutes: Long,
)

/** The operators' list of orders whose result is unknown (05 6-6), oldest first (아키텍처 Q-15: out of the controller). */
@Service
class AdminOrderQueries(private val orders: OrderStore, private val clock: Clock) {
    fun unknown(limit: Int): List<UnknownOrderView> {
        val now = clock.instant()
        return orders.idsIn(OrderStatus.UNKNOWN, now.plusSeconds(1), limit.coerceIn(1, MAX)).mapNotNull(orders::find)
            .filter { it.status == OrderStatus.UNKNOWN }.map { view(it, now) }
    }

    private fun view(order: TradeOrder, now: java.time.Instant) = UnknownOrderView(order.id, order.userId, order.accountId,
        order.environment, order.symbol, order.side.name, order.orderType.name, order.quantity.stripTrailingZeros().toPlainString(),
        order.sendAttempts, order.updatedAt.toString(), Duration.between(order.updatedAt, now).toMinutes())

    private companion object {
        const val MAX = 200
    }
}
