package com.pass.broker.virtual.domain

import com.pass.core.Currency
import com.pass.core.Market
import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.time.Instant

enum class AccountStatus { OPEN, CLOSED }

/** Why an account closed (결정 B4, V6): 탈퇴 or 초기화. A RESET account is followed by a new one with the next [VirtualAccount.generation]. */
enum class CloseReason { WITHDRAWN, RESET }

/** One user's virtual account for one market (09 4.2). At most one OPEN per (user, market). */
@Entity
@Table(name = "virtual_account")
class VirtualAccount(
    @Id @Column(name = "account_id", length = 36) val accountId: String,
    @Column(name = "user_id", length = 36) val userId: String,
    @Enumerated(EnumType.STRING) val market: Market,
    @Enumerated(EnumType.STRING) val currency: Currency,
    @Column(name = "opened_at") val openedAt: Instant,
) : AuditedEntity() {
    @Enumerated(EnumType.STRING)
    var status: AccountStatus = AccountStatus.OPEN
        protected set

    @Column(name = "closed_at")
    var closedAt: Instant? = null
        protected set

    @Enumerated(EnumType.STRING)
    @Column(name = "close_reason")
    var closeReason: CloseReason? = null
        protected set

    /** 회차 (B4): 1 for the first account of (user, market), +1 per reset. */
    @Column(name = "generation")
    var generation: Int = 1
        protected set

    @Column(name = "previous_account_id")
    var previousAccountId: String? = null
        protected set

    @Version
    var version: Long = 0
        protected set

    /** Why new orders are stopped (`LEDGER_MISMATCH`, 09 9장). Null = orders allowed. */
    @Column(name = "order_hold")
    var orderHold: String? = null
        protected set

    val open: Boolean get() = status == AccountStatus.OPEN

    fun ownedBy(userId: String?): Boolean = userId != null && this.userId == userId

    fun hold(reason: String) { orderHold = reason }

    /** An operator lifted the hold after the ledger matched again (09 9장, 12단계). */
    fun releaseHold() { orderHold = null }

    fun close(at: Instant, reason: CloseReason) {
        if (!open) return
        status = AccountStatus.CLOSED
        closedAt = at
        closeReason = reason
    }

    val withdrawn: Boolean get() = closeReason == CloseReason.WITHDRAWN

    /**
     * 결정 B4 "하루 1번" (시장 현지 날짜): this account was itself opened by a reset on [now]'s local date. A first account
     * (round 1) never counts, so a new user may reset on the day they joined.
     */
    fun resetOn(now: Instant): Boolean = previousAccountId != null && market.dateOf(openedAt) == market.dateOf(now)

    /** The next round after a reset: same user, market and currency, [generation] + 1, pointing back here (V6). */
    fun successor(accountId: String, at: Instant): VirtualAccount {
        check(closeReason == CloseReason.RESET) { "only a reset account has a successor" }
        return VirtualAccount(accountId, userId, market, currency, at).also {
            it.generation = generation + 1
            it.previousAccountId = this.accountId
        }
    }
}
