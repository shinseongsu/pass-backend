package com.pass.account.application.port

import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.Holding
import com.pass.account.domain.copy.CopiedBalance
import com.pass.account.domain.copy.ExecutionCopy
import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.copy.LivePrice
import com.pass.account.domain.copy.OrderCopy
import com.pass.account.domain.copy.OrderLine
import com.pass.contracts.internal.broker.BrokerAccountView
import java.time.Instant

/** The copy in Vitess (03 4.1). Every call names the user: it is the shard key. */
interface CopyStore {
    fun ledgers(userId: String): List<LedgerCopy>
    fun ledger(userId: String, accountId: String): LedgerCopy?
    fun upsertLedger(userId: String, account: BrokerAccountView)

    /** Marks the account as replaced by a reset (결정 B4). False when it was unknown or already marked. */
    fun closeReset(userId: String, accountId: String): Boolean

    /** Replaces the account's holdings with [balance] and moves the ledger to ACTIVE. Returns false if the ledger is unknown. */
    fun replaceBalance(userId: String, accountId: String, balance: CopiedBalance): Boolean
    fun balance(userId: String, ledger: LedgerCopy): AccountSnapshot?
    fun markStale(userId: String, accountId: String)
    fun touched(userId: String, accountId: String, at: Instant)
    fun reconciled(userId: String, accountId: String, at: Instant, reason: String, result: String, differences: List<String>)

    /** Writes the order only when [order] is newer than the stored one (03 7.2). */
    fun applyOrder(order: OrderCopy): Boolean
    fun addExecution(execution: ExecutionCopy): Boolean
    fun orders(userId: String, accountId: String, limit: Int): List<OrderLine>

    /** The copy's lines for these orders of one user, keyed by order ID (order reconcile, 보안 L-28). */
    fun orderLines(userId: String, orderIds: Collection<String>): Map<String, OrderLine>

    /**
     * Sets the order to broker-virtual's closed state (보안 L-28). An existing row keeps its `order_version` (a newer trade event
     * still applies); a missing one is inserted at version 0 with the ledger's market and currency.
     */
    fun fixOrder(userId: String, ledger: LedgerCopy, line: OrderLine, insert: Boolean)

    /**
     * 결정 C3: open lines (not FILLED·CANCELED·REJECTED) last changed before [before], the ones asked about longest ago first,
     * at most [limit]. A scatter query across shards on purpose (the sweep looks at every user).
     */
    fun staleOpenOrders(before: Instant, limit: Int): List<com.pass.account.domain.copy.OpenOrderRef>

    /** Remembers that this line was asked about at [at] (V6 `checked_at`). */
    fun orderChecked(userId: String, orderId: String, at: Instant)

    /** Deletes the line only if it is still open and unchanged since before [before] (a real event meanwhile wins). */
    fun removeOrphan(userId: String, orderId: String, before: Instant): Boolean

    /** Ledgers with events after the last reconcile, or STALE ones (03 9.2), at most [limit]. */
    fun needingReconcile(limit: Int): List<LedgerCopy>

    /** How many accounts needed fixing at least [minStreak] reconciles in a row (`ledger.drift_streak`, V3). */
    fun driftingAccounts(minStreak: Int): Int
}

/** `processed_event` (01 4.4): true the first time a group sees an event. */
interface ProcessedEvents {
    fun firstTime(userId: String, group: String, event: ConsumedEvent): Boolean
}

data class ConsumedEvent(
    val eventId: String, val eventType: String, val topic: String, val partition: Int, val offset: Long,
    val aggregateId: String, val aggregateVersion: Long, val occurredAt: Instant, val traceId: String?,
)

/** broker-virtual's balance API, called on behalf of [userId] (its owner check still applies, 09 6.3). */
interface VirtualLedgerSource {
    fun accounts(userId: String): List<BrokerAccountView>
    fun balance(userId: String, accountId: String): AccountSnapshot

    /** The account's latest orders as broker-virtual has them (at most 50, newest first — what the screen shows). */
    fun orders(userId: String, accountId: String): List<OrderLine>

    /**
     * One order of the account (결정 C3). Null only when broker-virtual answered `ORDER_NOT_FOUND` for an account the user owns;
     * any other failure (account unknown, no answer) is an [com.pass.account.application.AccountFailure].
     */
    fun order(userId: String, accountId: String, orderId: String): OrderLine?
}

/**
 * Redis `market:quote:*` for the owner's own account (04 2-1 뜻 ③): only sources allowed by `OwnAccountQuoteUse`,
 * `state=LIVE` only. Keyed by symbol. A failing Redis gives an empty map (the snapshot's prices stay).
 */
fun interface LivePrices {
    fun forOwnAccount(market: String, holdings: List<Holding>): Map<String, LivePrice>
}

/**
 * Redis `account:summary:{accountId}:{market}` (03 5장): the copied balance (before live prices) with the ledger version it
 * was read at. A cached value older than the ledger's version is ignored. [any] is the Vitess-down fallback (03 10장).
 * Every call fails soft: Redis trouble = no cache.
 */
interface SummaryCache {
    fun get(userId: String, ledger: LedgerCopy): AccountSnapshot?
    fun put(userId: String, ledger: LedgerCopy, snapshot: AccountSnapshot)
    fun any(userId: String, accountId: String): AccountSnapshot?
}

/** Operators' view of the copy (02 6.3.1): every account row of one user, also the old rounds a reset replaced. */
fun interface AdminCopyReads {
    fun accountIds(userId: String): List<String>
}
