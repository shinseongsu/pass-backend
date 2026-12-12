package com.pass.account.application.copy

import com.pass.account.application.AccountFailure
import com.pass.account.application.port.CopyStore
import com.pass.account.application.port.VirtualLedgerSource
import com.pass.account.application.stream.CopyChanged
import com.pass.account.domain.copy.OrderCopyRules
import java.time.Clock
import java.time.Duration
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service

/**
 * 가짜 사본 줄 정리 (결정 C3, 보안 L-30, 03 13-3 `COPY` 전환 조건 ⑤). The order reconcile (L-28) compares only broker-virtual's
 * latest 50 orders, so a copy line for an order broker-virtual never had (a forged `trade.order-event`, old data) stays open
 * forever — and deleting what is missing from those 50 would also delete real orders that merely fell out of them. So each
 * open line older than [olderThan] is asked about by its own ID: broker-virtual answers `ORDER_NOT_FOUND` → the line is
 * deleted; broker-virtual has closed it → it is set to broker-virtual's state (as L-28 does); still open → kept. Any failed
 * question leaves the line alone. Never called inside a transaction (HTTP calls).
 */
@Service
class OrphanOrderSweep(
    private val store: CopyStore,
    private val source: VirtualLedgerSource,
    private val log: CopyLog,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
) {
    data class Result(val asked: Int, val removed: Int, val fixed: Int, val failed: Int)

    fun run(olderThan: Duration, limit: Int): Result {
        val now = clock.instant()
        val before = now.minus(olderThan)
        var removed = 0
        var fixed = 0
        var failed = 0
        val due = store.staleOpenOrders(before, limit)
        for (ref in due) {
            val broker = try {
                source.order(ref.userId, ref.accountId, ref.orderId)
            } catch (failure: AccountFailure) {
                failed++
                log.warn("account.copy.orphan-check-failed", "accountId" to ref.accountId, "orderId" to ref.orderId, "errorClass" to failure.code)
                store.orderChecked(ref.userId, ref.orderId, now)
                continue
            }
            when {
                broker == null -> if (store.removeOrphan(ref.userId, ref.orderId, before)) {
                    removed++
                    events.publishEvent(CopyChanged(ref.userId, ref.accountId, CopyChanged.Kind.ORDER, ref.orderId, "REMOVED"))
                    log.warn("account.copy.orphan-removed", "accountId" to ref.accountId, "orderId" to ref.orderId)
                }
                broker.status in OrderCopyRules.CLOSED -> store.ledger(ref.userId, ref.accountId)?.let { ledger ->
                    store.fixOrder(ref.userId, ledger, broker, insert = false)
                    fixed++
                    events.publishEvent(CopyChanged(ref.userId, ref.accountId, CopyChanged.Kind.ORDER, ref.orderId, broker.status))
                    log.warn("account.copy.orphan-closed", "accountId" to ref.accountId, "orderId" to ref.orderId, "status" to broker.status)
                }
            }
            if (broker != null) store.orderChecked(ref.userId, ref.orderId, now)
        }
        if (due.isNotEmpty()) {
            log.info("account.copy.orphan-sweep", "asked" to due.size, "removed" to removed, "fixed" to fixed, "failed" to failed)
        }
        return Result(due.size, removed, fixed, failed)
    }
}
