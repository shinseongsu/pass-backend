package com.pass.trade.domain

import com.pass.core.Market
import com.pass.core.OrderStatus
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
import java.math.MathContext
import java.math.RoundingMode
import java.time.Instant

/** A checked new-order request (05 6-1), the fields that make the order. */
data class OrderDraft(
    val clientOrderId: String, val requestHash: String, val userId: String, val accountId: String, val environment: String,
    val market: Market, val symbol: String, val exchange: String, val side: Side, val orderType: OrderType,
    val quantity: BigDecimal, val price: BigDecimal?, val currency: String, val source: String,
    /** 19-d C-2: KRW to spend of a crypto market buy; [quantity] is 0 then. */
    val orderAmount: BigDecimal? = null,
)

/**
 * An order (05 4-1). Rows change only under `SELECT ... FOR UPDATE`, through [move], which checks the state machine and
 * adds one to [version]; the caller writes the matching `order_event` and outbox rows in the same transaction.
 */
@Entity
@Table(name = "orders")
class TradeOrder(
    @Id val id: String,
    @Column(name = "client_order_id") val clientOrderId: String,
    @Column(name = "request_hash") val requestHash: String,
    @Column(name = "user_id") val userId: String,
    @Column(name = "account_id") val accountId: String,
    val environment: String,
    @Enumerated(EnumType.STRING) val market: Market,
    val symbol: String,
    @Column(name = "exchange_code") val exchange: String,
    @Enumerated(EnumType.STRING) val side: Side,
    @Enumerated(EnumType.STRING) @Column(name = "order_type") val orderType: OrderType,
    quantity: BigDecimal,
    val price: BigDecimal?,
    val currency: String,
    val source: String,
    @Column(name = "trace_id") val traceId: String?,
    /** 19-d C-2: KRW to spend of a crypto market buy (Upbit `ord_type=price`); null for every other order. */
    @Column(name = "order_amount") val orderAmount: BigDecimal? = null,
    /**
     * B5: STOCK, ETF, ETN, CRYPTO from instrument's order rules, looked up once when the order is made and passed to
     * broker-virtual (its rates: 국내 ETF·ETN 매도세 0). Null = could not be looked up; broker-virtual uses the default.
     */
    @Column(name = "instrument_type") val instrumentType: String? = null,
) : AuditedEntity() {
    /** The ordered quantity; an amount order starts at 0 and takes the bought quantity from its fill. */
    var quantity: BigDecimal = quantity
        protected set

    val kind: String = "NEW"
    val broker: String = "VIRTUAL"

    @Enumerated(EnumType.STRING)
    var status: OrderStatus = OrderStatus.CREATED
        protected set

    var version: Long = 1
        protected set

    @Column(name = "reject_kind") var rejectKind: String? = null
        protected set
    @Column(name = "reject_code") var rejectCode: String? = null
        protected set
    @Column(name = "close_reason") var closeReason: String? = null
        protected set
    @Column(name = "filled_quantity") var filledQuantity: BigDecimal = BigDecimal.ZERO
        protected set
    @Column(name = "avg_fill_price") var avgFillPrice: BigDecimal? = null
        protected set
    @Column(name = "broker_order_no") var brokerOrderNo: String? = null
        protected set
    @Column(name = "send_attempts") var sendAttempts: Int = 0
        protected set
    @Column(name = "ever_unknown") var everUnknown: Boolean = false
        protected set
    @Column(name = "sending_at") var sendingAt: Instant? = null
        protected set

    val remaining: BigDecimal get() = (quantity - filledQuantity).max(BigDecimal.ZERO)

    /** One step of the state machine (or a notice that keeps the state, version +1 all the same). */
    fun move(to: OrderStatus) {
        OrderStateMachine.check(status, to)
        if (to == OrderStatus.UNKNOWN) everUnknown = true
        status = to
        version += 1
    }

    fun startSending(at: Instant) { move(OrderStatus.SENDING); sendAttempts = 1; sendingAt = at }

    /** The second and last try after a certain NOT_SENT (05 6-3); the state stays SENDING. */
    fun retrySending() { check(status == OrderStatus.SENDING && sendAttempts == 1); sendAttempts = 2 }

    fun reject(kind: String, code: String?) { move(OrderStatus.REJECTED); rejectKind = kind; rejectCode = code?.take(40) }

    fun accept(brokerOrderNo: String?) { move(OrderStatus.ACCEPTED); this.brokerOrderNo = brokerOrderNo ?: this.brokerOrderNo }

    fun cancel(reason: String) { move(OrderStatus.CANCELED); closeReason = reason.take(20) }

    /** Adds a fill up to [cumulative]; the filled quantity never goes down and never passes [quantity]. */
    fun fill(cumulative: BigDecimal, price: BigDecimal, brokerOrderNo: String?) {
        // An amount order (C-2) learns its quantity from the fill: broker-virtual fills it whole, at once.
        if (orderAmount != null && quantity.signum() == 0) quantity = cumulative
        val target = cumulative.min(quantity)
        require(target > filledQuantity) { "fills only add" }
        val added = target - filledQuantity
        val paid = (avgFillPrice ?: BigDecimal.ZERO) * filledQuantity + price * added
        // 4 decimals for stocks as before, 8 for coins (C-6): an amount order or a coin price may need them.
        avgFillPrice = paid.divide(target, MathContext.DECIMAL64).setScale(if (market == Market.CRYPTO) 8 else 4, RoundingMode.HALF_UP)
        filledQuantity = target
        this.brokerOrderNo = this.brokerOrderNo ?: brokerOrderNo
        move(if (target >= quantity) OrderStatus.FILLED else OrderStatus.PARTIALLY_FILLED)
    }

    /** A notice without a state change (attention), version +1 so receivers keep the order of events (05 7-1). */
    fun notice() { version += 1 }

    companion object {
        fun create(id: String, draft: OrderDraft, traceId: String?, instrumentType: String?) = TradeOrder(id, draft.clientOrderId,
            draft.requestHash, draft.userId, draft.accountId, draft.environment, draft.market, draft.symbol, draft.exchange, draft.side,
            draft.orderType, draft.quantity, draft.price, draft.currency, draft.source, traceId, draft.orderAmount, instrumentType)
    }
}
