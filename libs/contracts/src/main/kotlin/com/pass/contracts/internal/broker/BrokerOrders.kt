package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonFormat
import com.pass.core.Broker
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.time.Instant

/**
 * `POST /internal/v1/broker/orders` (06 6-1 shape, broker-virtual differences in 09 6.2). The user is the signed
 * `X-Pass-User-Id` header, never a body field. `brokerRequestId` = `<orderId>:<attempt>` is the idempotency key.
 */
data class BrokerOrderRequest(
    val brokerRequestId: String,
    val clientOrderId: String,
    val orderId: String,
    val accountId: String,
    val environment: String,
    val market: Market,
    val exchange: String,
    val symbol: String,
    val side: Side,
    val orderType: OrderType,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal?,
    val currency: String,
    /**
     * 19-d C-2: a crypto market buy names the KRW to spend instead of a quantity (Upbit `ord_type=price`). Then
     * [quantity] is 0 and the quantity is decided at the fill. Null for every other order. Additive field.
     */
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val orderAmount: BigDecimal? = null,
    /**
     * B5: the instrument type from instrument's order rules (`STOCK`, `ETF`, `ETN`, `CRYPTO`), passed on by trade-server so
     * broker-virtual charges the right rates (국내 ETF·ETN 매도세 0). Null when it could not be looked up: the market's
     * default rates apply. Additive field.
     */
    val instrumentType: String? = null,
)

/** `POST /internal/v1/broker/orders/cancel` (06 6-2). For broker-virtual the target is the order ID itself. */
data class BrokerCancelRequest(
    val brokerRequestId: String,
    val orderId: String,
    val accountId: String,
    val environment: String,
    val targetBrokerOrderKey: String,
)

/** Always 200; the outcome is in the body (06 6-1 분류 규칙). */
enum class BrokerOutcome { ACCEPTED, REJECTED, UNKNOWN, NOT_SENT }

data class BrokerOrderResult(
    val brokerRequestId: String,
    val outcome: BrokerOutcome,
    /** NOT_SENT, BROKER_REJECTED, UNKNOWN_RESULT, RATE_LIMITED; null when accepted. */
    val failureClass: String?,
    val brokerOrderKey: String?,
    val brokerAcceptedAt: Instant?,
    /** Why it was refused, e.g. INSUFFICIENT_CASH, MARKET_CLOSED, QUOTE_UNAVAILABLE (broker-virtual codes, 09 8장). */
    val brokerCode: String?,
    val replayed: Boolean,
    val broker: Broker,
)

/** `GET /internal/v1/broker/orders/by-request/{brokerRequestId}`: the stored result and the order's state now (05 0장). */
data class BrokerOrderState(
    val result: BrokerOrderResult,
    /** ACCEPTED, PARTIALLY_FILLED, FILLED, CANCELED, REJECTED. */
    val status: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val filledQuantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val averageFillPrice: BigDecimal?,
)
