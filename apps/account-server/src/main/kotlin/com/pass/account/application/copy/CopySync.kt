package com.pass.account.application.copy

import com.pass.account.application.AccountFailure
import com.pass.account.application.port.CopyStore
import com.pass.account.application.port.VirtualLedgerSource
import com.pass.account.application.stream.CopyChanged
import com.pass.account.domain.copy.CopiedBalance
import com.pass.account.domain.copy.CopyRules
import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.copy.SnapshotSource
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.support.logging.TraceIds
import java.time.Clock
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service

/**
 * Pulls broker-virtual's answer into the copy (03 9.2 대사 단계 1·2·4). broker-virtual is the real ledger (03 0장): when
 * the copy and it disagree, broker-virtual wins. Never called inside a database transaction (an HTTP call would hold
 * the shard's row locks). A failed pull leaves the old copy readable and marks it STALE for the reconcile job.
 */
@Service
class CopySync(
    private val store: CopyStore,
    private val source: VirtualLedgerSource,
    private val log: CopyLog,
    private val clock: Clock,
    private val events: ApplicationEventPublisher,
    private val orders: OrderCopyCheck,
) {
    /** First sight of a user (screen or event): their accounts and balances. */
    fun bootstrap(userId: String) {
        val accounts = try {
            source.accounts(userId)
        } catch (failure: AccountFailure) {
            log.warn("account.copy.bootstrap-failed", "errorClass" to failure.code)
            return
        }
        accounts.forEach { store.upsertLedger(userId, it) }
        accounts.forEach { refresh(userId, it.accountId, SnapshotSource.BOOTSTRAP) }
        log.info("account.copy.bootstrapped", "accounts" to accounts.size)
    }

    /**
     * 결정 B4: [previousAccountId] was replaced by [account] (the next round). The new ledger is copied with its balance and
     * the old one leaves the lists (its rows stay). Safe to repeat: the reset answer and `broker.account.reset` both call it.
     */
    fun newRound(userId: String, previousAccountId: String, account: BrokerAccountView) {
        if (store.ledgers(userId).isEmpty()) return bootstrap(userId)
        store.upsertLedger(userId, account)
        val closed = store.closeReset(userId, previousAccountId)
        refresh(userId, account.accountId, SnapshotSource.EVENT)
        log.info("account.copy.new-round", "accountId" to account.accountId, "previousAccountId" to previousAccountId,
            "generation" to account.generation, "closed" to closed)
    }

    /** Re-reads one account's balance. Returns the differences against the copy it replaced (null = the pull failed). */
    fun refresh(userId: String, accountId: String, reason: SnapshotSource): List<String>? {
        val ledger = store.ledger(userId, accountId) ?: return null
        val before = store.balance(userId, ledger)
        val fresh = try {
            source.balance(userId, accountId)
        } catch (failure: AccountFailure) {
            store.markStale(userId, accountId)
            events.publishEvent(CopyChanged(userId, accountId, CopyChanged.Kind.STALE))
            log.warn("account.copy.refresh-failed", "accountId" to accountId, "reason" to reason.name, "errorClass" to failure.code)
            return null
        }
        store.replaceBalance(userId, accountId, CopiedBalance(fresh, reason, TraceIds.current()))
        events.publishEvent(CopyChanged(userId, accountId, CopyChanged.Kind.BALANCE))
        val differences = before?.let { CopyRules.differences(fresh, it) } ?: emptyList()
        log.info("account.copy.refreshed", "accountId" to accountId, "reason" to reason.name, "holdings" to fresh.holdings.size,
            "diffCount" to differences.size)
        return differences
    }

    /** The reconcile job (03 9.2, 2분마다 — 사용자 결정 03 14장 4번): refresh and record whether the copy had drifted. */
    fun reconcile(limit: Int): Int {
        val due = store.needingReconcile(limit)
        due.forEach { ledger -> reconcileOne(ledger, if (ledger.status.name == "STALE") "STALE" else "SCHEDULED") }
        return due.size
    }

    /**
     * One account against broker-virtual: MATCHED, FIXED (the copy had drifted and now follows) or FAILED (a pull failed).
     * Balance and holdings first, then the latest orders (보안 L-28); one `reconcile_run` row for both.
     */
    fun reconcileOne(ledger: LedgerCopy, reason: String): String {
        val balance = refresh(ledger.userId, ledger.accountId, SnapshotSource.RECONCILE)
        val orderFields = orders.check(ledger)
        val differences = balance.orEmpty() + orderFields.orEmpty()
        val result = when { balance == null || orderFields == null -> "FAILED"; differences.isEmpty() -> "MATCHED"; else -> "FIXED" }
        store.reconciled(ledger.userId, ledger.accountId, clock.instant(), reason, result, differences)
        if (result != "MATCHED") {
            log.warn("account.reconcile.diff", "accountId" to ledger.accountId, "reason" to reason, "result" to result,
                "diffCount" to differences.size, "fields" to differences.take(10).joinToString(","))
        }
        return result
    }
}
