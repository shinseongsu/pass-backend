package com.pass.account.application.copy

import com.pass.account.application.AccountFailure
import com.pass.account.application.port.CopyStore
import com.pass.account.application.port.VirtualLedgerSource
import com.pass.account.application.stream.CopyChanged
import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.copy.OrderCopyRules
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service

/**
 * The order part of the copy reconcile (보안 L-28, 03 13-3 `COPY` 전환 조건 ③). Orders change only by events, so a lost event
 * or a forged one with a huge `aggregateVersion` (every real event after it is "stale") would stay on the COPY screen.
 * broker-virtual's latest 50 orders (what the screen shows) are compared; a closed one the copy shows differently is set to
 * broker-virtual's value. Called after the balance part, never inside a transaction (an HTTP call).
 */
@Service
class OrderCopyCheck(
    private val store: CopyStore,
    private val source: VirtualLedgerSource,
    private val log: CopyLog,
    private val events: ApplicationEventPublisher,
) {
    /** Field names that differed and were fixed; null when broker-virtual could not be read (the run is FAILED). */
    fun check(ledger: LedgerCopy): List<String>? {
        val broker = try {
            source.orders(ledger.userId, ledger.accountId)
        } catch (failure: AccountFailure) {
            log.warn("account.reconcile.orders-failed", "accountId" to ledger.accountId, "errorClass" to failure.code)
            return null
        }
        val drifts = OrderCopyRules.drifts(broker, store.orderLines(ledger.userId, broker.map { it.orderId }))
        drifts.forEach { drift ->
            store.fixOrder(ledger.userId, ledger, drift.broker, drift.missing)
            events.publishEvent(CopyChanged(ledger.userId, ledger.accountId, CopyChanged.Kind.ORDER, drift.broker.orderId, drift.broker.status))
            log.warn("account.reconcile.order-fixed", "accountId" to ledger.accountId, "orderId" to drift.broker.orderId,
                "status" to drift.broker.status, "fields" to drift.fields.joinToString(","))
        }
        return drifts.flatMap { it.fields }
    }
}
