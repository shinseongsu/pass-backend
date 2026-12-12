package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.MarketHours
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.core.Market
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * 장 마감 미체결 정리 (사용자 결정 2026-12-09, 기획 제안 P-10 채택; 09 8장 7번): open virtual orders end with the regular
 * session. Each is canceled like a user cancel (cash or shares released, RELEASE ledger line, `cancel-accepted` with reason
 * `DAY_END`). Two cases, checked every minute:
 * - an order from an earlier trade date (market-local date) is always canceled — also on a developer's machine;
 * - today's orders once the market is known to be closed, only where orders are limited to the regular session
 *   ([VirtualSettings.requireRegularSession]; then no order can be accepted after the close, so "closed" means "after").
 * KRX after-market (16:00~20:00) and US pre/after-hours orders are not accepted at all, so nothing waits for them.
 * Coins (C-3) are left alone: they trade around the clock and wait until the user cancels.
 */
@Service
class DayEndCancel(
    private val orders: OrderStore,
    private val accounts: AccountStore,
    private val cancels: CancelWork,
    private val hours: MarketHours,
    private val settings: VirtualSettings,
    private val transactions: TransactionTemplate,
    private val log: VirtualLog,
    private val clock: Clock,
) {
    fun run(market: Market): Int {
        // C-3: coin orders stay until the user cancels them; a market without a close has no day end.
        if (market.continuous) return 0
        val today = OrderRequestCheck.tradeDate(market, clock.instant())
        val closed = settings.requireRegularSession && hours.open(market) == false
        val ids = orders.openIdsUpTo(market, if (closed) today else today.minusDays(1))
        var canceled = 0
        ids.forEach { orderId ->
            try {
                val done = transactions.execute {
                    val order = orders.find(orderId) ?: return@execute false
                    // Account row first, as for a withdrawal (L-16), then order → cash → position inside CancelWork.
                    val account = accounts.lock(order.accountId) ?: return@execute false
                    cancels.cancelLocked(orderId, account, REASON)
                } == true
                if (done) canceled++
            } catch (failure: RuntimeException) {
                log.warn("virtual.day-end.cancel-failed", "orderId" to orderId, "errorClass" to failure.javaClass.simpleName)
            }
        }
        if (ids.isNotEmpty()) log.info("virtual.day-end.canceled", "market" to market.name, "count" to canceled, "tradeDate" to today.toString())
        return canceled
    }

    companion object {
        const val REASON = "DAY_END"
    }
}
