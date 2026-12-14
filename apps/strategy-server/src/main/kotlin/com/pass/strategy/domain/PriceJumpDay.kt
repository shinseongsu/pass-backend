package com.pass.strategy.domain

import com.pass.core.Market
import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalDate

/**
 * 권리락일 (07 A7): the first day of new prices of [symbol] after a split or reverse split ([jumpOn], market date), from
 * `corporate-action.schedule`. Rule strategies rest that day; price conditions made before it are finished. [version] is
 * the event's aggregateVersion: an older event never replaces a newer one.
 */
@Entity
@Table(name = "price_jump_day")
class PriceJumpDay(
    @Id @Column(name = "action_id") val actionId: String,
    @Enumerated(EnumType.STRING) val market: Market,
    val symbol: String,
    actionType: String,
    jumpOn: LocalDate,
    canceled: Boolean,
    version: Long,
) : AuditedEntity() {
    @Column(name = "action_type") var actionType: String = actionType
        protected set

    @Column(name = "jump_on") var jumpOn: LocalDate = jumpOn
        protected set

    var canceled: Boolean = canceled
        protected set

    var version: Long = version
        protected set

    @Column(name = "settled_at") var settledAt: Instant? = null
        protected set

    /** A newer event: true when anything changed. A moved day is settled again on the new day. */
    fun update(type: String, day: LocalDate, isCanceled: Boolean, newVersion: Long): Boolean {
        if (newVersion <= version) return false
        if (day != jumpOn) settledAt = null
        actionType = type
        jumpOn = day
        canceled = isCanceled
        version = newVersion
        return true
    }

    fun settle(at: Instant) { settledAt = at }

    /** Start of [jumpOn] in the market's own time: price conditions made before it use the old prices. */
    val startsAt: Instant get() = jumpOn.atStartOfDay(market.zone).toInstant()
}
