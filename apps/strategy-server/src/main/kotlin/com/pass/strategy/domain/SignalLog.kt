package com.pass.strategy.domain

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant

/** BUY, SELL or SKIP (a judgement that sent nothing, with its reason). */
enum class SignalKind { BUY, SELL, SKIP }

/**
 * One judgement (07 A4 `signal_log`). Saved before the order, so its ID (rule strategies) or the strategy's ID makes the
 * same clientOrderId when it is sent again. The order columns follow trade's answer (a conditional UPDATE while no event
 * was applied) and then `trade.order-event`.
 */
@Entity
@Table(name = "signal_log")
class SignalLog(
    @Id val id: String,
    @Column(name = "strategy_id") val strategyId: String,
    @Column(name = "user_id") val userId: String,
    val kind: String,
    val reason: String,
    val inputs: String,
    @Column(name = "quote_at") val quoteAt: Instant?,
    @Column(name = "client_order_id") val clientOrderId: String?,
) : AuditedEntity() {
    @Column(name = "order_id")
    var orderId: String? = null
        protected set

    @Column(name = "order_result")
    var orderResult: String? = null
        protected set

    @Column(name = "reject_code")
    var rejectCode: String? = null
        protected set

    @Column(name = "order_version")
    var orderVersion: Long = 0
        protected set

    /** `trade.order-event`: applied only when [version] is newer than the last one (07 A7). */
    fun follow(orderId: String, status: String, rejectCode: String?, version: Long): Boolean {
        if (version <= orderVersion) return false
        this.orderId = orderId
        orderResult = status
        if (rejectCode != null) this.rejectCode = rejectCode
        orderVersion = version
        return true
    }
}
