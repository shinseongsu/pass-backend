package com.pass.risk.infrastructure.persistence

import com.pass.risk.domain.DailyUsage
import com.pass.risk.domain.KillSwitch
import com.pass.risk.domain.LimitReservation
import com.pass.risk.domain.RiskCheckRecord
import com.pass.risk.domain.UsageKey
import jakarta.persistence.LockModeType
import java.time.LocalDate
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface KillSwitchRepository : JpaRepository<KillSwitch, String> {
    /** `FOR SHARE` (05 6-8 (1)): waits for a switch being turned on, then sees it. */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select k from KillSwitch k where k.scope in :scopes order by k.scope")
    fun shared(scopes: List<String>): List<KillSwitch>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select k from KillSwitch k where k.scope = :scope")
    fun lock(scope: String): KillSwitch?
}

interface DailyUsageRepository : JpaRepository<DailyUsage, UsageKey> {
    /** `FOR UPDATE` in scope order (ALL before STRATEGY:...), so two checks never lock in opposite order (05 6-8 (3)). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "select u from DailyUsage u where u.key.accountId = :accountId and u.key.tradeDate = :tradeDate " +
            "and u.key.scope in :scopes order by u.key.scope",
    )
    fun lock(accountId: String, tradeDate: LocalDate, scopes: List<String>): List<DailyUsage>

    fun findByUserIdAndKeyAccountIdAndKeyTradeDateAndKeyScope(userId: String, accountId: String, tradeDate: LocalDate, scope: String): DailyUsage?
}

interface ReservationRepository : JpaRepository<LimitReservation, String> {
    @Query("select count(r) from LimitReservation r where r.accountId = :accountId and r.symbol = :symbol and r.side = :side " +
        "and r.quantity = :quantity and r.createdAt >= :since")
    fun countSame(accountId: String, symbol: String, side: String, quantity: java.math.BigDecimal, since: java.time.Instant): Long

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from LimitReservation r where r.orderId = :orderId")
    fun lock(orderId: String): LimitReservation?
}

interface RiskCheckRepository : JpaRepository<RiskCheckRecord, String> {
    fun findFirstByOrderIdOrderByCreatedAt(orderId: String): RiskCheckRecord?
}
