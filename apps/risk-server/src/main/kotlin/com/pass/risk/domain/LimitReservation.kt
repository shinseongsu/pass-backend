package com.pass.risk.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

/** How one order event changes a reservation (05 6-8 예약 확정·해제 표). */
data class Settlement(val filledKrw: BigDecimal, val releasedKrw: BigDecimal, val uncount: Boolean)

/**
 * The amount one approved order holds against today's limits (05 6-8). Changed by `trade.order-event` only, newest
 * version wins ([lastOrderVersion]). Sells hold no buy amount; they only count as an order.
 */
@Entity
@Table(name = "limit_reservation")
class LimitReservation(
    @Id @Column(name = "order_id") val orderId: String,
    @Column(name = "user_id") val userId: String,
    @Column(name = "account_id") val accountId: String,
    @Column(name = "trade_date") val tradeDate: LocalDate,
    val scopes: String,
    val symbol: String,
    val side: String,
    @Column(name = "amount_krw") val amountKrw: BigDecimal,
    val quantity: BigDecimal,
    @Column(name = "fx_rate") val fxRate: BigDecimal?,
) : AuditedEntity() {
    @Column(name = "filled_quantity")
    var filledQuantity: BigDecimal = BigDecimal.ZERO
        protected set

    @Column(name = "filled_amount_krw")
    var filledAmountKrw: BigDecimal = BigDecimal.ZERO
        protected set

    var status: String = "ACTIVE"
        protected set

    @Column(name = "last_order_version")
    var lastOrderVersion: Long = 0
        protected set

    private val buy: Boolean get() = side == "BUY"
    private val open: Boolean get() = status == "ACTIVE"
    private val heldKrw: BigDecimal get() = if (buy) (amountKrw - filledAmountKrw).max(BigDecimal.ZERO) else BigDecimal.ZERO

    /** False = an old or repeated event (`aggregateVersion` not newer): nothing changes. */
    fun accepts(orderVersion: Long): Boolean = orderVersion > lastOrderVersion

    /** A fill up to [cumulative] at [price] (order currency). The filled value moves from reserved to filled. */
    fun fill(cumulative: BigDecimal, price: BigDecimal, orderVersion: Long): Settlement {
        lastOrderVersion = orderVersion
        if (!open || cumulative <= filledQuantity) return Settlement(BigDecimal.ZERO, BigDecimal.ZERO, false)
        // 19-d C-2: an amount order (quantity 0) learns its quantity from the fill and is filled whole at once.
        val byAmount = quantity.signum() == 0
        val delta = (if (byAmount) cumulative else cumulative.min(quantity)) - filledQuantity
        val value = if (buy) (delta * price * (fxRate ?: BigDecimal.ONE)).setScale(4, RoundingMode.UP).min(heldKrw) else BigDecimal.ZERO
        filledQuantity += delta
        filledAmountKrw += value
        if (byAmount || filledQuantity >= quantity) {
            // Fully filled: what was held beyond the fill value (market-order buffer, better price) goes back.
            val rest = heldKrw
            status = "CONFIRMED"
            return Settlement(value, rest, false)
        }
        return Settlement(value, BigDecimal.ZERO, false)
    }

    /** Rejected or canceled: whatever is still held goes back. [uncount] when the order never left (05 6-8). */
    fun release(orderVersion: Long, uncount: Boolean): Settlement {
        lastOrderVersion = orderVersion
        if (!open) return Settlement(BigDecimal.ZERO, BigDecimal.ZERO, false)
        val rest = heldKrw
        status = if (filledQuantity.signum() > 0) "PARTIAL_RELEASED" else "RELEASED"
        return Settlement(BigDecimal.ZERO, rest, uncount)
    }

    fun seen(orderVersion: Long) {
        lastOrderVersion = orderVersion
    }
}
