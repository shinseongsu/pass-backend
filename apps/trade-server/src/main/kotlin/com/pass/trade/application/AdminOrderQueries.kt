package com.pass.trade.application

import com.pass.contracts.internal.trade.StrategySources
import com.pass.core.OrderStatus
import com.pass.trade.application.port.AdminOrderReads
import com.pass.trade.application.port.OrderEventLine
import com.pass.trade.application.port.OrderFillLine
import com.pass.trade.application.port.OrderSearch
import com.pass.trade.application.port.OrderStore
import com.pass.trade.domain.TradeOrder
import java.time.Clock
import java.time.Duration
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** One UNKNOWN order for operators. No account numbers; IDs only. [unknownSince] = its last change (SENDING → UNKNOWN). */
data class UnknownOrderView(
    val orderId: String, val userId: String, val accountId: String, val environment: String, val symbol: String, val side: String,
    val orderType: String, val quantity: String, val sendAttempts: Int, val unknownSince: String, val minutes: Long,
)

/** One order in the operators' search (02 6.3.1): the screen's order fields plus who, where from and which strategy. */
data class AdminOrderRow(
    val order: OrderView, val userId: String, val market: String, val currency: String, val source: String, val strategyId: String?,
    val updatedAt: String,
)

data class AdminOrderPage(val orders: List<AdminOrderRow>, val nextCursor: String?)

data class AdminOrderDetail(val row: AdminOrderRow, val events: List<AdminEventView>, val fills: List<AdminFillView>)

data class AdminEventView(
    val version: Long, val type: String, val from: String?, val to: String, val cause: String, val rejectKind: String?,
    val rejectCode: String?, val attention: String?, val traceId: String?, val at: String,
)

data class AdminFillView(val executionNo: String, val quantity: String, val price: String, val executedAt: String)

/**
 * Operators' order reads (05 6-6 UNKNOWN list, 02 6.3.1 search and detail), out of the controller (아키텍처 Q-15). Read-only:
 * nothing here locks a row, changes a state or sends anything.
 */
@Service
class AdminOrderQueries(private val orders: OrderStore, private val reads: AdminOrderReads, private val clock: Clock) {
    fun unknown(limit: Int): List<UnknownOrderView> {
        val now = clock.instant()
        return orders.idsIn(OrderStatus.UNKNOWN, now.plusSeconds(1), limit.coerceIn(1, MAX)).mapNotNull(orders::find)
            .filter { it.status == OrderStatus.UNKNOWN }.map { view(it, now) }
    }

    /**
     * Newest first, a cursor page. Without a user or an account the period must be given and at most 31 days: `orders` is
     * indexed by (user, time) and (account, time), so an open-ended search would read the whole table.
     */
    @Transactional(readOnly = true)
    fun search(criteria: OrderSearch): AdminOrderPage {
        if (criteria.userId == null && criteria.accountId == null) {
            val (from, to) = (criteria.from ?: throw period()) to (criteria.to ?: throw period())
            if (!to.isAfter(from) || Duration.between(from, to) > MAX_PERIOD) throw period()
        }
        val limit = criteria.limit.coerceIn(1, MAX_PAGE)
        val rows = reads.search(criteria.copy(limit = limit + 1))
        val page = rows.take(limit)
        return AdminOrderPage(page.map(::row), if (rows.size > limit) page.last().id else null)
    }

    /** One order with its whole event history and fills. [userId], when given, must be the owner (else not found). */
    @Transactional(readOnly = true)
    fun detail(orderId: String, userId: String?): AdminOrderDetail? {
        val order = orders.find(orderId)?.takeIf { userId == null || it.userId == userId } ?: return null
        return AdminOrderDetail(row(order), reads.events(orderId).map(::event), reads.fills(orderId).map(::fill))
    }

    private fun row(order: TradeOrder) = AdminOrderRow(OrderView.of(order), order.userId, order.market.name, order.currency,
        order.source, order.source.takeIf(StrategySources.PATTERN::matches)?.removePrefix(StrategySources.PREFIX), order.updatedAt.toString())

    private fun event(line: OrderEventLine) = AdminEventView(line.version, line.type, line.from, line.to, line.cause, line.rejectKind,
        line.rejectCode, line.attention, line.traceId, line.at.toString())

    private fun fill(line: OrderFillLine) = AdminFillView(line.executionNo, line.quantity.stripTrailingZeros().toPlainString(),
        line.price.stripTrailingZeros().toPlainString(), line.executedAt.toString())

    private fun view(order: TradeOrder, now: java.time.Instant) = UnknownOrderView(order.id, order.userId, order.accountId,
        order.environment, order.symbol, order.side.name, order.orderType.name, order.quantity.stripTrailingZeros().toPlainString(),
        order.sendAttempts, order.updatedAt.toString(), Duration.between(order.updatedAt, now).toMinutes())

    private fun period() = TradeFailure(400, "PERIOD_REQUIRED", "회원이나 계좌 없이 찾을 때는 31일 이내 기간이 필요해요.")

    private companion object {
        const val MAX = 200
        const val MAX_PAGE = 100
        val MAX_PERIOD: Duration = Duration.ofDays(31)
    }
}
