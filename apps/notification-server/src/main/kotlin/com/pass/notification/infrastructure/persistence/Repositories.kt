package com.pass.notification.infrastructure.persistence

import java.time.Instant
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface DeliveryRepository : JpaRepository<DeliveryRow, String> {
    /** `INSERT IGNORE` on the unique key (dedupe_key, channel): 0 rows = already handled (07 B4). JPA cannot say this. */
    @Modifying
    @Query(
        nativeQuery = true,
        value = "INSERT IGNORE INTO notification_delivery (id, dedupe_key, channel, audience, user_id, template_code, severity, rendered, " +
            "status, attempts, event_id, topic, occurred_at, trace_id, version, created_at, updated_at) VALUES (:id, :dedupeKey, :channel, " +
            ":audience, :userId, :template, :severity, :rendered, 'PENDING', 0, :eventId, :topic, :occurredAt, :traceId, 0, :now, :now)",
    )
    fun insertIgnore(id: String, dedupeKey: String, channel: String, audience: String, userId: String?, template: String, severity: String,
                     rendered: String, eventId: String?, topic: String?, occurredAt: Instant, traceId: String?, now: Instant): Int

    @Query("select d from DeliveryRow d where d.status in ('FAILED', 'PENDING') and (d.nextAttemptAt is null or d.nextAttemptAt <= :now) " +
        "order by d.createdAt")
    fun due(now: Instant, page: Pageable): List<DeliveryRow>

    @Query("select d from DeliveryRow d where d.userId = :userId and d.channel = 'INBOX' and d.createdAt >= :from and d.createdAt < :to " +
        "order by d.createdAt desc")
    fun inbox(userId: String, from: Instant, to: Instant, page: Pageable): List<DeliveryRow>

    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM notification_delivery WHERE created_at < :before LIMIT :limit")
    fun deleteOlderThan(before: Instant, limit: Int): Int
}

interface HealthStateRepository : JpaRepository<HealthStateRow, String>
