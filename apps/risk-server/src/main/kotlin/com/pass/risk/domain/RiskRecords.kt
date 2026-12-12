package com.pass.risk.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Embeddable
import jakarta.persistence.EmbeddedId
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.io.Serializable
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** One kill switch scope (05 6-9). Changed only under `FOR UPDATE`; [version] is the `risk.kill-switch` aggregate version. */
@Entity
@Table(name = "kill_switch")
class KillSwitch(@Id val scope: String) : AuditedEntity() {
    var state: String = "OFF"
        protected set

    @Column(name = "trigger_kind")
    var triggerKind: String = "MANUAL"
        protected set

    var reason: String = ""
        protected set

    var version: Long = 1
        protected set

    @Column(name = "changed_at")
    var changedAt: Instant = Instant.EPOCH
        protected set

    val on: Boolean get() = state == "ON"

    /** False when nothing changed (already in that state): no new version, no event. */
    fun change(on: Boolean, trigger: String, why: String, at: Instant): Boolean {
        if (this.on == on) return false
        state = if (on) "ON" else "OFF"
        triggerKind = trigger
        reason = why.take(200)
        version += 1
        changedAt = at
        return true
    }
}

@Embeddable
data class UsageKey(
    @Column(name = "account_id") val accountId: String = "",
    @Column(name = "trade_date") val tradeDate: LocalDate = LocalDate.EPOCH,
    val scope: String = "",
) : Serializable

/** Today's use of one account (05 6-8). Every check locks its rows `FOR UPDATE`, so changes here never race. */
@Entity
@Table(name = "daily_usage")
class DailyUsage(@EmbeddedId val key: UsageKey, @Column(name = "user_id") val userId: String) : AuditedEntity() {
    @Column(name = "order_count")
    var orderCount: Int = 0
        protected set

    @Column(name = "reserved_amount_krw")
    var reservedAmountKrw: BigDecimal = BigDecimal.ZERO
        protected set

    @Column(name = "filled_amount_krw")
    var filledAmountKrw: BigDecimal = BigDecimal.ZERO
        protected set

    var version: Long = 0
        protected set

    val buyAmountKrw: BigDecimal get() = reservedAmountKrw + filledAmountKrw

    fun reserve(buyAmount: BigDecimal) {
        orderCount += 1
        reservedAmountKrw += buyAmount
        version += 1
    }

    /** Moves [filled] from reserved to filled and drops [released] from reserved; [uncount] gives the order count back. */
    fun settle(filled: BigDecimal, released: BigDecimal, uncount: Boolean) {
        reservedAmountKrw = (reservedAmountKrw - filled - released).max(BigDecimal.ZERO)
        filledAmountKrw += filled
        if (uncount && orderCount > 0) orderCount -= 1
        version += 1
    }
}

/** A decision, kept forever (insert only). [inputs] holds the quote and limits used; it is never sent to a screen. */
@Entity
@Table(name = "risk_check")
class RiskCheckRecord(
    @Id val id: String,
    @Column(name = "order_id") val orderId: String,
    @Column(name = "user_id") val userId: String,
    val decision: String,
    @Column(name = "reject_code") val rejectCode: String?,
    @Column(name = "amount_krw") val amountKrw: BigDecimal?,
    @Column(columnDefinition = "json") val inputs: String,
    @Column(name = "trace_id") val traceId: String?,
) : AuditedEntity()
