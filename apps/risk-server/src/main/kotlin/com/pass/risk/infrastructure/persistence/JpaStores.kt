package com.pass.risk.infrastructure.persistence

import com.pass.core.UuidV7
import com.pass.risk.application.port.CheckStore
import com.pass.risk.application.port.ConsumedEvent
import com.pass.risk.application.port.KillSwitchStore
import com.pass.risk.application.port.LimitOverrides
import com.pass.risk.application.port.ProcessedEvents
import com.pass.risk.application.port.ReservationStore
import com.pass.risk.application.port.UsageStore
import com.pass.risk.domain.DailyUsage
import com.pass.risk.domain.KillSwitch
import com.pass.risk.domain.LimitReservation
import com.pass.risk.domain.RiskCheckRecord
import com.pass.risk.domain.UsageKey
import com.pass.support.persistence.PersistenceClock
import jakarta.persistence.EntityManager
import java.math.BigDecimal
import java.sql.Date
import java.sql.Timestamp
import java.time.LocalDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class JpaKillSwitchStore(private val repository: KillSwitchRepository, private val jdbc: JdbcClient) : KillSwitchStore {
    override fun shared(scopes: List<String>) = repository.shared(scopes)
    override fun lock(scope: String) = repository.lock(scope)
    override fun all(): List<KillSwitch> = repository.findAll().sortedBy { it.scope }

    override fun history(switch: KillSwitch, traceId: String?) {
        val now = Timestamp.from(PersistenceClock.now())
        jdbc.sql(
            """
            INSERT INTO kill_switch_history (id, scope, state, trigger_kind, reason, version, trace_id, created_at, updated_at)
            VALUES (:id, :scope, :state, :trigger, :reason, :version, :traceId, :now, :now)
            """.trimIndent(),
        ).param("id", UuidV7.next().toString()).param("scope", switch.scope).param("state", switch.state)
            .param("trigger", switch.triggerKind).param("reason", switch.reason).param("version", switch.version)
            .param("traceId", traceId).param("now", now).update()
    }
}

@Repository
class JpaUsageStore(private val repository: DailyUsageRepository, private val jdbc: JdbcClient, private val entities: EntityManager) : UsageStore {
    override fun prepare(keys: List<UsageKey>, userId: String) {
        val now = Timestamp.from(PersistenceClock.now())
        keys.forEach { key ->
            // INSERT IGNORE has no JPA form (05 6-8 (2)); the row exists afterwards whoever made it.
            jdbc.sql(
                """
                INSERT IGNORE INTO daily_usage (account_id, trade_date, scope, user_id, order_count, reserved_amount_krw,
                  filled_amount_krw, version, created_at, updated_at)
                VALUES (:account, :date, :scope, :user, 0, 0, 0, 0, :now, :now)
                """.trimIndent(),
            ).param("account", key.accountId).param("date", Date.valueOf(key.tradeDate)).param("scope", key.scope)
                .param("user", userId).param("now", now).update()
        }
    }

    override fun lock(keys: List<UsageKey>): List<DailyUsage> {
        entities.flush()
        val first = keys.first()
        require(keys.all { it.accountId == first.accountId && it.tradeDate == first.tradeDate }) { "one account and day per lock" }
        return repository.lock(first.accountId, first.tradeDate, keys.map { it.scope })
    }

    override fun ofUser(userId: String, accountId: String, tradeDate: LocalDate) =
        repository.findByUserIdAndKeyAccountIdAndKeyTradeDateAndKeyScope(userId, accountId, tradeDate, "ALL")
}

@Repository
class JpaReservationStore(private val repository: ReservationRepository, private val entities: EntityManager, private val jdbc: JdbcClient) :
    ReservationStore {
    override fun countSame(accountId: String, symbol: String, side: String, quantity: BigDecimal, since: java.time.Instant): Int =
        repository.countSame(accountId, symbol, side, quantity, since).toInt()
    override fun pendingBuyKrw(accountId: String, symbol: String, since: java.time.Instant): BigDecimal = jdbc.sql(
        """
        SELECT COALESCE(SUM(amount_krw), 0) FROM limit_reservation
        WHERE account_id = :a AND symbol = :s AND side = 'BUY' AND (status = 'ACTIVE' OR (created_at > :since AND status <> 'RELEASED'))
        """.trimIndent(),
    // created_at is written by JPA in UTC (hibernate.jdbc.time_zone); a plain Timestamp parameter would be sent in the JVM's
    // zone (found in the 7회차 run: KST vs UTC, so nothing looked "after" the snapshot). Bind the UTC wall time instead.
    ).param("a", accountId).param("s", symbol).param("since", java.time.LocalDateTime.ofInstant(since, java.time.ZoneOffset.UTC))
        .query(BigDecimal::class.java).single()

    override fun find(orderId: String): LimitReservation? = repository.findById(orderId).orElse(null)
    override fun lock(orderId: String) = repository.lock(orderId)

    /** Always an INSERT: a second reservation for the same order fails on the key instead of merging. */
    override fun insert(reservation: LimitReservation) { entities.persist(reservation); entities.flush() }
}

@Repository
class JpaCheckStore(private val repository: RiskCheckRepository, private val entities: EntityManager) : CheckStore {
    override fun firstOf(orderId: String) = repository.findFirstByOrderIdOrderByCreatedAt(orderId)
    override fun insert(record: RiskCheckRecord) { entities.persist(record) }
}

@Repository
class JdbcLimitOverrides(private val jdbc: JdbcClient) : LimitOverrides {
    override fun of(scopes: List<String>): List<Pair<String, BigDecimal>> {
        val rows = jdbc.sql("SELECT scope, limit_key, limit_value FROM risk_limit WHERE enabled = TRUE AND scope IN (:scopes)")
            .param("scopes", scopes).query { rs, _ -> Triple(rs.getString(1), rs.getString(2), rs.getBigDecimal(3)) }.list()
        return rows.sortedBy { scopes.indexOf(it.first) }.map { it.second to it.third }
    }
}

/** `processed_event` with `INSERT IGNORE` (01 4.4): 0 rows = this group already handled the event. */
@Repository
class JdbcProcessedEvents(private val jdbc: JdbcClient) : ProcessedEvents {
    override fun firstTime(group: String, event: ConsumedEvent): Boolean {
        val now = Timestamp.from(PersistenceClock.now())
        return jdbc.sql(
            """
            INSERT IGNORE INTO processed_event (consumer_group, event_id, event_type, topic, partition_no, offset_no, aggregate_id,
              aggregate_version, created_at, updated_at)
            VALUES (:group, :eventId, :type, :topic, :partition, :offset, :aggregateId, :version, :now, :now)
            """.trimIndent(),
        ).param("group", group).param("eventId", event.eventId).param("type", event.eventType).param("topic", event.topic)
            .param("partition", event.partition).param("offset", event.offset).param("aggregateId", event.aggregateId)
            .param("version", event.aggregateVersion).param("now", now).update() == 1
    }
}
