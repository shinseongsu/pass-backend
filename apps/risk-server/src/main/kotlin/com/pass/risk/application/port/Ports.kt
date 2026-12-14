package com.pass.risk.application.port

import com.pass.core.Market
import com.pass.risk.domain.DailyUsage
import com.pass.risk.domain.KillSwitch
import com.pass.risk.domain.LimitReservation
import com.pass.risk.domain.QuoteFacts
import com.pass.risk.domain.RiskCheckRecord
import com.pass.risk.domain.UsageKey
import java.math.BigDecimal
import java.time.LocalDate

/** Redis `market:quote:*` (04 5.1), read only. Null when the key is missing or Redis does not answer in time. */
interface QuoteReader {
    fun latest(market: Market, exchange: String, symbol: String): QuoteFacts?
}

/** instrument-server, cached. Null = unknown (instrument down and nothing cached); callers treat unknown as "no". */
interface ReferenceData {
    /** Listed, halted and tick bands of one instrument (05 6-7 3번·5번), cached; never throws. */
    fun instrument(exchange: String, symbol: String): com.pass.risk.domain.InstrumentFacts
    fun sessionOpen(market: Market): Boolean?
    /** KRW per one USD for overseas orders. */
    fun usdKrw(): BigDecimal?
}

/**
 * 11·12번's account snapshot (05 6-7, 4-2 `account_snapshot`): account-server's risk-snapshot in KRW. Kept in risk's table and
 * asked again only when older than a minute; when account does not answer the stored one is returned (the rules judge its
 * age). Null = nothing at all. [fxToKrw] converts a non-KRW account. Never throws.
 */
interface AccountSnapshots {
    fun current(userId: String, accountId: String, fxToKrw: BigDecimal?): com.pass.risk.domain.AccountFacts?
}

/** `risk_limit` overrides for the given scopes: limit key → value, narrowest scope last. */
interface LimitOverrides {
    fun of(scopes: List<String>): List<Pair<String, BigDecimal>>
}

/** `risk_limit` as operators see and change it (02 6.3). Callers run inside a transaction; [lock] reads `FOR UPDATE`. */
interface LimitAdminStore {
    fun all(): List<com.pass.risk.domain.LimitOverride>
    fun lock(scope: String, key: String): com.pass.risk.domain.LimitOverride?
    /** Inserts the row, or updates value and `enabled` and adds 1 to its version. */
    fun write(scope: String, key: String, value: BigDecimal, enabled: Boolean)
    /** One insert-only `risk_limit_history` line. */
    fun history(scope: String, key: String, before: BigDecimal?, after: BigDecimal?, changedBy: String, reason: String, traceId: String?)
}

/** Callers run inside a transaction. `lock*` reads `FOR UPDATE`; [KillSwitchStore.shared] reads `FOR SHARE` (05 6-8). */
interface KillSwitchStore {
    fun shared(scopes: List<String>): List<KillSwitch>
    fun lock(scope: String): KillSwitch?
    fun all(): List<KillSwitch>
    fun history(switch: KillSwitch, traceId: String?)
}

interface UsageStore {
    /**
     * `INSERT IGNORE` the rows. Run it in its own short transaction before the check's: inside one transaction the shared
     * lock of a duplicate insert, upgraded by `FOR UPDATE`, deadlocks two first checks of the day (실행에서 확인).
     */
    fun prepare(keys: List<UsageKey>, userId: String)
    /** Locks the rows in key order (ALL before STRATEGY:<name>). */
    fun lock(keys: List<UsageKey>): List<DailyUsage>
    fun ofUser(userId: String, accountId: String, tradeDate: LocalDate): DailyUsage?
}

interface ReservationStore {
    /** 13번: this account's approved orders with the same symbol, side and quantity since [since]. */
    fun countSame(accountId: String, symbol: String, side: String, quantity: BigDecimal, since: java.time.Instant): Int
    /** 12번: buy reservations of the symbol still ACTIVE, or made after [since] and not released (not in the snapshot yet). */
    fun pendingBuyKrw(accountId: String, symbol: String, since: java.time.Instant): BigDecimal
    fun find(orderId: String): LimitReservation?
    fun lock(orderId: String): LimitReservation?
    fun insert(reservation: LimitReservation)
}

interface CheckStore {
    fun firstOf(orderId: String): RiskCheckRecord?
    fun insert(record: RiskCheckRecord)
}

/** `risk.kill-switch` and `risk.alert` through the outbox, in the caller's transaction (05 7-2, 8장). */
interface RiskEvents {
    fun killSwitchChanged(switch: KillSwitch)
}

/** `processed_event` (01 4.4): false when this consumer group already handled the event. */
interface ProcessedEvents {
    fun firstTime(group: String, event: ConsumedEvent): Boolean
}

data class ConsumedEvent(
    val eventId: String, val eventType: String, val topic: String, val partition: Int, val offset: Long,
    val aggregateId: String, val aggregateVersion: Long,
)
