package com.pass.broker.virtual.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.io.Serializable
import java.math.BigDecimal
import java.math.RoundingMode

/** A rule of the ledger was about to break (09 4.2 원장 규칙). The change is refused, never "fixed up". */
class LedgerRefusal(val code: String) : RuntimeException(code, null, false, false)

/** Cash of one account. `available = total - reserved` is what new buy orders may use (09 4.2). */
@Entity
@Table(name = "cash_balance")
class CashBalance(
    @Id @Column(name = "account_id", length = 36) val accountId: String,
    total: BigDecimal,
) : AuditedEntity() {
    var total: BigDecimal = total
        protected set

    var reserved: BigDecimal = BigDecimal.ZERO
        protected set

    @Version
    var version: Long = 0
        protected set

    val available: BigDecimal get() = total - reserved

    fun reserve(amount: BigDecimal) {
        require(amount.signum() >= 0)
        if (available < amount) throw LedgerRefusal("INSUFFICIENT_CASH")
        reserved += amount
    }

    fun release(amount: BigDecimal) {
        require(amount.signum() >= 0 && amount <= reserved) { "release more than reserved" }
        reserved -= amount
    }

    /** Money leaves the account (a buy fill, a fee). Never below the reserved amount. */
    fun pay(amount: BigDecimal) {
        require(amount.signum() >= 0)
        if (total - amount < reserved) throw LedgerRefusal("INSUFFICIENT_CASH")
        total -= amount
    }

    fun receive(amount: BigDecimal) {
        require(amount.signum() >= 0)
        total += amount
    }
}

@Embeddable
data class PositionKey(
    @Column(name = "account_id", length = 36) val accountId: String,
    @Column(name = "symbol") val symbol: String,
) : Serializable

/** Shares of one symbol in one account. `quantity - reservedQuantity` is what new sell orders may use. */
@Entity
@Table(name = "position")
class Position(
    @EmbeddedId val key: PositionKey,
    val exchange: String,
) : AuditedEntity() {
    var quantity: BigDecimal = BigDecimal.ZERO
        protected set

    @Column(name = "reserved_quantity")
    var reservedQuantity: BigDecimal = BigDecimal.ZERO
        protected set

    @Column(name = "average_price")
    var averagePrice: BigDecimal = BigDecimal.ZERO
        protected set

    @Version
    var version: Long = 0
        protected set

    val available: BigDecimal get() = quantity - reservedQuantity

    fun reserve(amount: BigDecimal) {
        if (available < amount) throw LedgerRefusal("INSUFFICIENT_QUANTITY")
        reservedQuantity += amount
    }

    fun release(amount: BigDecimal) {
        require(amount.signum() >= 0 && amount <= reservedQuantity) { "release more than reserved" }
        reservedQuantity -= amount
    }

    /**
     * Moving average of fill prices only; fees stay out (기획 제안 P-13 검토 대기, coins 기획 6-3 the same). Kept to
     * [scale] decimals, HALF_UP: 4 for stocks as before, 8 for coins (C-6).
     */
    fun bought(amount: BigDecimal, price: BigDecimal, scale: Int = 4) {
        val cost = averagePrice * quantity + price * amount
        quantity += amount
        averagePrice = cost.divide(quantity, scale, RoundingMode.HALF_UP)
    }

    /**
     * A split or reverse split (09 4.2-2): the whole holding becomes [quantityAfter] at [averagePriceAfter]. Only with
     * nothing reserved — the caller cancels the symbol's open orders first.
     */
    fun split(quantityAfter: BigDecimal, averagePriceAfter: BigDecimal) {
        require(reservedQuantity.signum() == 0) { "cancel open sell orders before a split" }
        require(quantityAfter.signum() >= 0)
        quantity = quantityAfter
        averagePrice = if (quantityAfter.signum() == 0) BigDecimal.ZERO else averagePriceAfter
    }

    /** A sell fill uses shares that its order reserved. */
    fun sold(amount: BigDecimal) {
        require(amount <= reservedQuantity) { "sell more than reserved" }
        reservedQuantity -= amount
        quantity -= amount
        if (quantity.signum() == 0) averagePrice = BigDecimal.ZERO
    }
}
