package com.pass.trade.application.port

import com.pass.core.OrderStatus
import com.pass.trade.domain.Cause
import com.pass.trade.domain.TradeOrder
import java.math.BigDecimal
import java.time.Instant

/** Orders. Callers run inside a transaction; [lock] reads `FOR UPDATE`. */
interface OrderStore {
    /** Always an INSERT: a second order with the same (user, clientOrderId) fails on the key, never merges. */
    fun insert(order: TradeOrder)
    fun lock(orderId: String): TradeOrder?
    fun find(orderId: String): TradeOrder?
    fun byClientOrderId(userId: String, clientOrderId: String): TradeOrder?
    /** IDs in [status] whose last change is older than [before] (recovery and the 1-minute watch, 05 9-0). */
    fun idsIn(status: OrderStatus, before: Instant, limit: Int): List<String>
}

/** `order_fill`: false when this (order, execution number) is already stored. */
interface FillStore {
    fun addIfNew(order: TradeOrder, executionNo: String, quantity: BigDecimal, price: BigDecimal, executedAt: Instant): Boolean
}

data class FillNote(val executionNo: String, val quantity: BigDecimal, val price: BigDecimal, val executedAt: Instant)

/** `order_event` + `trade.order-event` outbox row for the order's current version, in the caller's transaction (05 7-1). */
interface OrderEvents {
    fun record(order: TradeOrder, from: OrderStatus?, cause: Cause, lastFill: FillNote? = null, attention: String? = null)
}

/** risk-server `POST /internal/v1/risk/checks` (05 6-7). */
interface RiskGateway {
    fun check(order: TradeOrder): RiskAnswer
}

sealed interface RiskAnswer {
    data object Approved : RiskAnswer
    data class Rejected(val code: String, val message: String?) : RiskAnswer
    /** Time-out, 5xx or no connection: nothing was sent (05 6-2 4번). */
    data object Unavailable : RiskAnswer
}

/** broker-virtual-server orders (09 6.2). The signed user header travels with every call. */
interface BrokerGateway {
    fun place(order: TradeOrder, attempt: Int): BrokerAnswer
    fun cancel(order: TradeOrder): BrokerAnswer
    /** The stored result of one attempt (`by-request`), or [BrokerAnswer.Absent] when broker-virtual has none. */
    fun stored(order: TradeOrder, attempt: Int): BrokerAnswer
}

sealed interface BrokerAnswer {
    data class Accepted(val brokerOrderNo: String?) : BrokerAnswer
    data class Rejected(val code: String?) : BrokerAnswer
    /** Certainly not received (connection refused): safe to try once more with the next attempt number. */
    data object NotSent : BrokerAnswer
    data object RateLimited : BrokerAnswer
    /** Sent, no complete answer: never sent again, confirmed by asking (05 6-3). */
    data object Unknown : BrokerAnswer
    data object Absent : BrokerAnswer
}

/**
 * instrument-server order rules (03 6.5): the instrument's type (STOCK, ETF, ETN, CRYPTO) that broker-virtual's rates
 * depend on (B5). Null when instrument does not know it or does not answer: the order goes on and pays the default rates.
 */
interface InstrumentTypes {
    fun typeOf(exchange: String, symbol: String): String?
}

/** The user's own virtual accounts (broker-virtual `GET /internal/v1/broker/accounts`). */
interface AccountDirectory {
    fun accountsOf(userId: String): List<OwnedAccount>
}

data class OwnedAccount(val accountId: String, val environment: String)

/** `processed_event` (01 4.4): false when this consumer group already handled the event. */
interface ProcessedEvents {
    fun firstTime(group: String, event: ConsumedEvent): Boolean
}

data class ConsumedEvent(
    val eventId: String, val eventType: String, val topic: String, val partition: Int, val offset: Long,
    val aggregateId: String, val aggregateVersion: Long,
)

/** What operators search orders by (02 6.3.1). [after] is the last order ID of the page before (UUID v7, newest first). */
data class OrderSearch(
    val userId: String?, val accountId: String?, val symbol: String?, val status: com.pass.core.OrderStatus?,
    val from: Instant?, val to: Instant?, val after: String?, val limit: Int,
)

/** One `order_event` row as operators see it: allow-listed `detail` keys only. */
data class OrderEventLine(
    val version: Long, val type: String, val from: String?, val to: String, val cause: String, val rejectKind: String?,
    val rejectCode: String?, val attention: String?, val traceId: String?, val at: Instant,
)

data class OrderFillLine(val executionNo: String, val quantity: BigDecimal, val price: BigDecimal, val executedAt: Instant)

/** Operators' read-only order lookups (02 6.3.1). Nothing here locks or writes. */
interface AdminOrderReads {
    fun search(criteria: OrderSearch): List<TradeOrder>
    fun events(orderId: String): List<OrderEventLine>
    fun fills(orderId: String): List<OrderFillLine>
}
