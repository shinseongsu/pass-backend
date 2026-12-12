package com.pass.account.domain.copy

import com.pass.account.domain.AccountSnapshot
import java.math.BigDecimal
import java.time.Instant

/**
 * One copied virtual account (03 4.1 `ledger`): whose it is, and how fresh the copy is. Every copy row carries [userId],
 * the Vitess vindex column, so a user's rows live on one shard.
 */
data class LedgerCopy(
    val userId: String,
    val accountId: String,
    val market: String,
    val environment: String,
    val currency: String,
    val status: CopyStatus,
    val snapshotAt: Instant?,
    val lastEventAt: Instant?,
    val lastReconciledAt: Instant?,
    val version: Long,
    /** 회차 (결정 B4): 1 for the first account of (user, market), +1 per reset. */
    val generation: Int = 1,
    val openedAt: Instant? = null,
    /** RESET once a reset replaced this account (its rows stay as the old round); null while it is the current account. */
    val closeReason: String? = null,
)

/** ACTIVE: the copy follows events. STALE: a refresh failed; reads still answer, the reconcile job retries it. */
enum class CopyStatus { ACTIVE, STALE }

/** A balance copied from broker-virtual, with where it came from (03 4.1 `balance_snapshot.source`). */
data class CopiedBalance(val snapshot: AccountSnapshot, val source: SnapshotSource, val traceId: String?)

enum class SnapshotSource { BOOTSTRAP, EVENT, RECONCILE }

/** A trade order as of one `trade.order-event` (05 7-1). [version] is the event's aggregateVersion. */
data class OrderCopy(
    val userId: String,
    val orderId: String,
    val accountId: String,
    val clientOrderId: String,
    val market: String,
    val exchange: String?,
    val symbol: String,
    val side: String,
    val orderType: String,
    val price: BigDecimal?,
    val quantity: BigDecimal,
    val filledQuantity: BigDecimal,
    val avgFillPrice: BigDecimal?,
    val currency: String,
    val status: String,
    val rejectCode: String?,
    val closeReason: String?,
    val source: String?,
    val version: Long,
    val changedAt: Instant,
)

/** An open copy line to ask broker-virtual about (결정 C3): whose, in which account, which order. */
data class OpenOrderRef(val userId: String, val accountId: String, val orderId: String)

/** One fill from `broker.execution` (06 7-2). `(orderId, executionNo)` is unique. */
data class ExecutionCopy(
    val userId: String,
    val orderId: String,
    val executionNo: String,
    val accountId: String,
    val market: String,
    val exchange: String,
    val symbol: String,
    val side: String,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val currency: String,
    val executedAt: Instant,
)

/** An order line for the screen, the same fields broker-virtual's order list gives (09 6.2). */
data class OrderLine(
    val orderId: String,
    val clientOrderId: String,
    val symbol: String,
    val exchange: String?,
    val side: String,
    val orderType: String,
    val quantity: BigDecimal,
    val limitPrice: BigDecimal?,
    val status: String,
    val rejectCode: String?,
    val filledQuantity: BigDecimal,
    val averageFillPrice: BigDecimal?,
    val acceptedAt: Instant,
    val updatedAt: Instant,
)
