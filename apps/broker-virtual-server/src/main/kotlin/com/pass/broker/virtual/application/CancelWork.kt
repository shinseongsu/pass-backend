package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.ExecutionEvents
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.domain.EntryType
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.core.Side
import java.math.BigDecimal
import java.time.Clock
import org.springframework.stereotype.Component

/**
 * Cancels one open order inside the caller's transaction: lock order → cash → position (the same order everywhere, 09 8장 8번),
 * release what it held, write RELEASE, send `broker.execution.cancel-accepted`. Returns false when the order was not open.
 */
@Component
class CancelWork(
    private val orders: OrderStore,
    private val balances: BalanceStore,
    private val events: ExecutionEvents,
    private val ledger: LedgerWriter,
    private val log: VirtualLog,
    private val clock: Clock,
) {
    fun cancelLocked(orderId: String, account: VirtualAccount, reason: String): Boolean {
        val order = orders.lock(orderId) ?: return false
        if (!order.open) return false
        val cash = balances.lockCash(order.accountId) ?: error("cash row missing for ${order.accountId}")
        val held = order.cancel()
        val now = clock.instant()
        if (order.side == Side.BUY && held.cash.signum() > 0) {
            cash.release(held.cash)
            ledger.write(cash, LedgerWriter.Line(EntryType.RELEASE, reservedDelta = held.cash.negate(), symbol = order.symbol,
                orderId = order.orderId), now)
        }
        if (order.side == Side.SELL && held.quantity.signum() > 0) {
            val position = balances.lockPosition(order.accountId, order.symbol) ?: error("position missing for a sell order")
            position.release(held.quantity)
            balances.save(position)
            ledger.write(cash, LedgerWriter.Line(EntryType.RELEASE, symbol = order.symbol, reservedQuantityDelta = held.quantity.negate(),
                orderId = order.orderId), now)
        }
        balances.save(cash)
        orders.save(order)
        events.canceled(order, account, reason)
        log.info("virtual.order.canceled", "orderId" to order.orderId, "accountId" to order.accountId, "reason" to reason,
            "releasedCash" to held.cash.takeIf { it > BigDecimal.ZERO }?.toPlainString())
        return true
    }
}
