package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant

/** Topic owned by trade-server (05 7-1). Key: the order ID. */
object TradeTopics {
    const val ORDER_EVENT = "trade.order-event"
}

/**
 * `trade.order-event` types (05 7-1). The event type is `trade.order.<name in lower-case-hyphen>`. One `order_event` row =
 * one event = order version +1, so receivers drop any `aggregateVersion` not newer than the one they applied.
 * Not sent yet: `switch-offered`, `switch-resolved` (키움 전환은 주문 경로를 켤 때만).
 */
enum class TradeOrderEventType {
    CREATED, SENDING, ACCEPTED, REJECTED, UNKNOWN, PARTIALLY_FILLED, FILLED, CANCELED, ATTENTION_REQUIRED;

    val eventType: String get() = "trade.order.${name.lowercase().replace('_', '-')}"
}

/** The fill that caused a `partially-filled` or `filled` event. */
data class TradeLastFill(
    val executionNo: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal,
    val executedAt: Instant,
)

/**
 * `trade.order-event` payload (05 7-1). No account numbers; `accountId` is the internal UUID. `userId` lets per-user
 * receivers (risk limits, account copy, notification) find the owner without asking trade.
 */
data class TradeOrderPayload(
    val orderId: String,
    val clientOrderId: String,
    val kind: String,
    val parentOrderId: String?,
    val userId: String,
    val accountId: String,
    val market: String,
    val broker: String,
    val symbol: String,
    val exchangeCode: String?,
    val side: String,
    val orderType: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal?,
    val currency: String,
    val fromStatus: String?,
    val status: String,
    /** API, BROKER_RESPONSE, EXECUTION, RECOVERY, CONFIRM, MANUAL. */
    val cause: String,
    val brokerOrderNo: String?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val filledQuantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val avgFillPrice: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val remainingQuantity: BigDecimal,
    val lastFill: TradeLastFill?,
    val rejectKind: String?,
    val rejectCode: String?,
    val closeReason: String?,
    val source: String,
    /** Why a person should look, e.g. `TERMINAL_CONFLICT`, `UNKNOWN_TIMEOUT`; null otherwise. */
    val attention: String?,
    /** 19-d C-2: KRW to spend of a crypto market buy; its [quantity] becomes the filled quantity at the fill. */
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val orderAmount: BigDecimal? = null,
)
