package com.pass.strategy.domain

import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.time.LocalDate

enum class StrategyKind { PRICE_CONDITION, REGULAR_BUY, RULE }

/** ACTIVE: judging. TRIGGERED: a price condition fired and its one order is on the way. DONE: a price condition is over. */
enum class StrategyState { ACTIVE, TRIGGERED, DONE }

/** Why a strategy is off (07 A4 `stop_reason`). */
object StopReasons {
    const val USER = "USER"
    const val LIMIT_REACHED = "LIMIT_REACHED"
    const val RUNAWAY = "RUNAWAY"
    const val OPERATOR = "OPERATOR"
    const val EXPIRED = "EXPIRED"
    const val DONE = "DONE"
    /** T-1: refused for a reason that would come back (limits aside), or out of attempts. */
    const val REJECTED = "REJECTED"
    /** T-3: the owner left (`auth.user.withdrawn`). */
    const val WITHDRAWN = "WITHDRAWN"
    /** 07 A7 권리락일: a split or reverse split changed the prices of a price condition made before it. */
    const val CORPORATE_ACTION = "CORPORATE_ACTION"
}

/**
 * One user's strategy (07 A4). Orders go only to the owner's own virtual account of [environment] (`*-virtual`, 사용자 결정
 * 2026-12-13); the database CHECK and [create] both refuse anything else. [params] is the checked per-kind JSON (A4-1).
 * [version] is the optimistic lock: a price condition fires only by moving ACTIVE → TRIGGERED at the version it read.
 */
@Entity
@Table(name = "strategy")
class Strategy(
    @Id val id: String,
    @Column(name = "user_id") val userId: String,
    val name: String,
    @Enumerated(EnumType.STRING) val kind: StrategyKind,
    val environment: String,
    @Enumerated(EnumType.STRING) val market: Market,
    val exchange: String,
    val symbol: String,
    val params: String,
    enabled: Boolean,
    @Column(name = "next_run_on") var nextRunOn: LocalDate?,
) : AuditedEntity() {
    var enabled: Boolean = enabled
        protected set

    @Enumerated(EnumType.STRING)
    var state: StrategyState = StrategyState.ACTIVE
        protected set

    @Column(name = "stop_reason")
    var stopReason: String? = null
        protected set

    @Version
    var version: Long = 0
        protected set

    /** T-1: price-condition attempts that did not go through; the next one is `co-<id>-<attempt + 1>`. */
    var attempt: Int = 0
        protected set

    /** T-1: the market day from which a price condition may fire again (null = now). */
    @Column(name = "retry_on")
    var retryOn: LocalDate? = null
        protected set

    @Column(name = "last_reject_code")
    var lastRejectCode: String? = null
        protected set

    val source: String get() = "strategy:$id"

    fun turnOn() {
        check(state != StrategyState.DONE) { "a finished price condition cannot be turned on again" }
        enabled = true
        stopReason = null
    }

    fun turnOff(reason: String) {
        enabled = false
        stopReason = reason
    }

    /** A price condition's one shot (07 A7 "한 번만 나가게"); false when it already fired. */
    fun trigger(): Boolean {
        if (kind != StrategyKind.PRICE_CONDITION || state != StrategyState.ACTIVE || !enabled) return false
        state = StrategyState.TRIGGERED
        return true
    }

    /** Back to ACTIVE when it fired but nothing was saved or sent (a restart between the two steps, 07 A10). */
    fun rearm() {
        if (state == StrategyState.TRIGGERED) state = StrategyState.ACTIVE
    }

    /**
     * The price condition is over and off. [reason]: DONE (trade took the order), LIMIT_REACHED (a limit refused it),
     * REJECTED (refused for good); [code] is the refusal.
     */
    fun finish(reason: String = StopReasons.DONE, code: String? = null) {
        state = StrategyState.DONE
        lastRejectCode = code
        retryOn = null
        turnOff(reason)
    }

    /** T-1: refused for a passing reason: back to ACTIVE, on again from [from] (the next market day) with a new attempt. */
    fun retryFrom(from: LocalDate, code: String) {
        if (state == StrategyState.TRIGGERED) state = StrategyState.ACTIVE
        attempt += 1
        retryOn = from
        lastRejectCode = code
    }

    /**
     * T-1: trade took the order but refused it later (the order event): a finished condition opens again for the next
     * market day, on, with a new attempt.
     */
    fun reopenFrom(from: LocalDate, code: String) {
        state = StrategyState.ACTIVE
        enabled = true
        stopReason = null
        retryFrom(from, code)
    }

    /** The clientOrderId number of the next price-condition attempt. */
    val nextAttempt: Int get() = attempt + 1

    companion object {
        /** Only the user's own virtual environments (`kr-virtual`, `us-virtual`, `crypto-virtual`). */
        fun environmentOf(id: String?): InvestEnvironment? = InvestEnvironment.fromId(id)?.takeIf { it.orderAllowed }
    }
}
