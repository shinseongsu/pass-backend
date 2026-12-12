package com.pass.notification.infrastructure.persistence

import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import java.time.Instant

/** `notification_delivery` (V1). New rows come from [DeliveryRepository.insertIgnore]; JPA changes status afterwards. */
@Entity
@Table(name = "notification_delivery")
class DeliveryRow(
    @Id @Column(length = 36) val id: String,
    @Column(name = "dedupe_key") val dedupeKey: String,
    val channel: String,
    val audience: String,
    @Column(name = "user_id") val userId: String?,
    @Column(name = "template_code") val templateCode: String,
    val severity: String,
    val rendered: String,
    var status: String,
    var attempts: Int,
    @Column(name = "next_attempt_at") var nextAttemptAt: Instant?,
    @Column(name = "last_error") var lastError: String?,
    @Column(name = "event_id") val eventId: String?,
    val topic: String?,
    @Column(name = "occurred_at") val occurredAt: Instant,
    @Column(name = "sent_at") var sentAt: Instant?,
    @Column(name = "trace_id") val traceId: String?,
) : AuditedEntity() {
    @Version
    var version: Long = 0
        protected set
}

/** `broker_health_state` (V1): the last status per health key. */
@Entity
@Table(name = "broker_health_state")
class HealthStateRow(
    @Id @Column(name = "health_key") val healthKey: String,
    var status: String,
    @Column(name = "aggregate_version") var aggregateVersion: Long,
) : AuditedEntity() {
    @Version
    var version: Long = 0
        protected set
}
