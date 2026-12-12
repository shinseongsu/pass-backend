package com.pass.broker.virtual.domain

import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** No partial fills in the first version (09 8장 5번), so there is no PARTIALLY_FILLED here. */
enum class VirtualOrderStatus { ACCEPTED, FILLED, CANCELED, REJECTED }

/** What a new order asks for, after the request was checked. */
data class OrderTicket(
    val orderId: String, val brokerRequestId: String, val clientOrderId: String, val requestHash: String,
    val accountId: String, val side: Side, val orderType: OrderType, val symbol: String, val exchange: String,
    val quantity: BigDecimal, val limitPrice: BigDecimal?, val tradeDate: LocalDate, val acceptedAt: Instant, val traceId: String?,
    /** 19-d C-2: KRW to spend of a crypto market buy; then [quantity] is 0 until the fill. */
    val orderAmount: BigDecimal? = null,
    /** B5: STOCK, ETF, ETN, CRYPTO from instrument (via trade); null = unknown, the market's default rates. */
    val instrumentType: String? = null,
)

/**
 * A virtual order (09 4.2). `version` is a business counter, +1 per state change, and is the `aggregateVersion` of the
 * `broker.execution` events. Rows are changed only under `SELECT ... FOR UPDATE`, so no optimistic lock is needed.
 */
@Entity
@Table(name = "virtual_order")
class VirtualOrder(
    @Id @Column(name = "order_id", length = 36) val orderId: String,
    @Column(name = "broker_request_id") val brokerRequestId: String,
    @Column(name = "client_order_id") val clientOrderId: String,
    @Column(name = "request_hash") val requestHash: String,
    @Column(name = "account_id", length = 36) val accountId: String,
    @Enumerated(EnumType.STRING) val side: Side,
    @Enumerated(EnumType.STRING) @Column(name = "order_type") val orderType: OrderType,
    val symbol: String,
    val exchange: String,
    quantity: BigDecimal,
    @Column(name = "limit_price") val limitPrice: BigDecimal?,
    @Column(name = "trade_date") val tradeDate: LocalDate,
    @Column(name = "accepted_at") val acceptedAt: Instant,
    @Column(name = "trace_id", length = 32) val traceId: String?,
    /** 19-d C-2: KRW to spend of a crypto market buy (Upbit `ord_type=price`); null for every other order. */
    @Column(name = "order_amount") val orderAmount: BigDecimal? = null,
    /** B5: the instrument type its rates come from (국내 ETF·ETN 매도세 0); null = the market's default type. */
    @Column(name = "instrument_type") val instrumentType: String? = null,
) : AuditedEntity() {
    /** The ordered quantity. An amount order ([orderAmount]) starts at 0 and gets the bought quantity at its fill. */
    var quantity: BigDecimal = quantity
        protected set

    /** True for a crypto market buy by amount: the quantity is decided by the fill price (C-2). */
    val byAmount: Boolean get() = orderAmount != null

    @Enumerated(EnumType.STRING)
    var status: VirtualOrderStatus = VirtualOrderStatus.ACCEPTED
        protected set

    @Column(name = "reject_code")
    var rejectCode: String? = null
        protected set

    @Column(name = "filled_quantity")
    var filledQuantity: BigDecimal = BigDecimal.ZERO
        protected set

    @Column(name = "average_fill_price")
    var averageFillPrice: BigDecimal? = null
        protected set

    @Column(name = "reserved_cash")
    var reservedCash: BigDecimal = BigDecimal.ZERO
        protected set

    @Column(name = "reserved_quantity")
    var reservedQuantity: BigDecimal = BigDecimal.ZERO
        protected set

    /** P-03: true when a limit order could trade against the price seen at acceptance (it "came in crossing"). */
    @Column(name = "marketable_on_entry")
    var marketableOnEntry: Boolean = false
        protected set

    /** The order missed its first chance and now rests: a later fill is at the limit (G-4). Used once, never set back. */
    fun rested() { marketableOnEntry = false }

    fun marketableAt(price: BigDecimal?) {
        val limit = limitPrice ?: return
        marketableOnEntry = price != null && price.signum() > 0 && (if (side == Side.BUY) price <= limit else price >= limit)
    }

    var version: Long = 1
        protected set

    val open: Boolean get() = status == VirtualOrderStatus.ACCEPTED

    fun holds(cash: BigDecimal, shares: BigDecimal) {
        reservedCash = cash
        reservedQuantity = shares
    }

    fun reject(code: String) {
        status = VirtualOrderStatus.REJECTED
        rejectCode = code
    }

    /**
     * The whole quantity at [price]. Returns what the order still held, which the caller releases. An amount order passes
     * the quantity its amount bought ([bought]); every other order fills its own quantity.
     */
    fun fill(price: BigDecimal, bought: BigDecimal? = null): Held {
        check(open) { "only an open order fills" }
        if (byAmount) quantity = requireNotNull(bought) { "an amount order fills with the quantity it bought" }
        val held = Held(reservedCash, reservedQuantity)
        filledQuantity = quantity
        averageFillPrice = price
        status = VirtualOrderStatus.FILLED
        holds(BigDecimal.ZERO, BigDecimal.ZERO)
        version += 1
        return held
    }

    fun cancel(): Held {
        check(open) { "only an open order is canceled" }
        val held = Held(reservedCash, reservedQuantity)
        status = VirtualOrderStatus.CANCELED
        holds(BigDecimal.ZERO, BigDecimal.ZERO)
        version += 1
        return held
    }

    data class Held(val cash: BigDecimal, val quantity: BigDecimal)

    companion object {
        fun accept(ticket: OrderTicket) = VirtualOrder(ticket.orderId, ticket.brokerRequestId, ticket.clientOrderId, ticket.requestHash,
            ticket.accountId, ticket.side, ticket.orderType, ticket.symbol, ticket.exchange, ticket.quantity, ticket.limitPrice,
            ticket.tradeDate, ticket.acceptedAt, ticket.traceId, ticket.orderAmount, ticket.instrumentType)
    }
}

/** One fill of one order (09 4.2). `executionNo` starts at 1 inside the order. */
@Entity
@Table(name = "virtual_fill")
class VirtualFill(
    @Id @Column(name = "fill_id", length = 36) val fillId: String,
    @Column(name = "order_id", length = 36) val orderId: String,
    @Column(name = "execution_no") val executionNo: Int,
    val quantity: BigDecimal,
    val price: BigDecimal,
    val fee: BigDecimal,
    val tax: BigDecimal,
    @Column(name = "quote_event_id", length = 36) val quoteEventId: String,
    @Column(name = "filled_at") val filledAt: Instant,
) : AuditedEntity()
