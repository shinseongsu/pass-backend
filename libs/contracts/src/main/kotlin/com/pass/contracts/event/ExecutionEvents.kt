package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant

/** `broker.execution` (06 7-2): fills and cancel confirmations. broker-virtual sends it through its outbox (09 7장). */
object ExecutionTopics {
    /** Key: the order ID for broker-virtual (its broker order key is the order ID). */
    const val EXECUTION = "broker.execution"
}

/** `noticeType` values of 06 7-2. The event type is `broker.execution.<notice in lower-case-hyphen>`. */
enum class ExecutionNotice {
    ORDER_ACCEPTED,
    CANCEL_ACCEPTED,
    ORDER_REJECTED,
    FILL,
    ;

    val eventType: String get() = "${ExecutionTopics.EXECUTION}.${name.lowercase().replace('_', '-')}"
}

/**
 * `broker.execution` payload (06 7-2). No account numbers. `executionNo` is set for fills only; receivers drop
 * duplicates by `(orderId, executionNo)` as well as by `eventId`. `aggregateVersion` is the order's version.
 */
data class BrokerExecutionPayload(
    val broker: String,
    val accountId: String,
    val market: String,
    val exchange: String,
    val brokerOrderKey: String,
    val clientOrderId: String?,
    val orderId: String?,
    /** OURS for orders from trade; EXTERNAL is for KIS orders made outside this service. */
    val origin: String,
    val noticeType: ExecutionNotice,
    val executionNo: String?,
    val symbol: String,
    val side: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val orderQuantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val fillQuantity: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val fillPrice: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val cumulativeFilledQuantity: BigDecimal,
    val currency: String,
    val filledAt: Instant?,
    val receivedAt: Instant,
    /** WS, REST or VIRTUAL (broker-virtual's fill engine). */
    val source: String,
    /** broker-virtual only: fee and tax of this fill (0 until the 09 14장 decision, 임시값). */
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val fee: BigDecimal? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val tax: BigDecimal? = null,
    /** Why a cancel happened: USER_CANCEL, ACCOUNT_CLOSED (withdrawal), DAY_END (가상계좌 정규장 마감 정리, 09 8장 7번). */
    val reason: String? = null,
    /**
     * Owner of the account (broker-virtual only, 2026-12-09 9단계). account-server keeps its copy per user (Vitess vindex
     * `user_id`, 03 4.1) and reads the owner here instead of looking the account up on every shard. Additive field, same
     * schemaVersion; null from senders that do not know users (KIS paths).
     */
    val userId: String? = null,
)
