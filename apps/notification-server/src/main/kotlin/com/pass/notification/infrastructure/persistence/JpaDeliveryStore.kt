package com.pass.notification.infrastructure.persistence

import com.pass.core.UuidV7
import com.pass.notification.application.port.Delivery
import com.pass.notification.application.port.DeliveryStore
import com.pass.notification.application.port.HealthStates
import com.pass.notification.domain.Channel
import com.pass.notification.domain.DeliveryStatus
import com.pass.notification.domain.OutgoingMessage
import com.pass.support.persistence.PersistenceClock
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.springframework.data.domain.PageRequest
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
class JpaDeliveryStore(private val deliveries: DeliveryRepository) : DeliveryStore {
    @Transactional
    override fun addIfNew(message: OutgoingMessage, channel: Channel, text: String): String? {
        val id = UuidV7.next().toString()
        val now = PersistenceClock.now().truncatedTo(ChronoUnit.MICROS)
        val added = deliveries.insertIgnore(id, message.dedupeKey, channel.name, message.audience.name, message.userId, message.template.name,
            message.severity.name, text, message.eventId, message.topic, message.occurredAt, message.traceId, now)
        return if (added == 1) id else null
    }

    @Transactional
    override fun markSent(id: String, at: Instant) {
        val row = deliveries.findById(id).orElse(null) ?: return
        row.status = DeliveryStatus.SENT.name
        row.attempts += 1
        row.sentAt = at
        row.nextAttemptAt = null
        row.lastError = null
    }

    @Transactional
    override fun markFailed(id: String, errorClass: String, nextAttempt: Instant?) {
        val row = deliveries.findById(id).orElse(null) ?: return
        row.status = (if (nextAttempt == null) DeliveryStatus.DEAD else DeliveryStatus.FAILED).name
        row.attempts += 1
        row.nextAttemptAt = nextAttempt
        row.lastError = errorClass.take(255)
    }

    @Transactional(readOnly = true)
    override fun due(now: Instant, limit: Int): List<Delivery> = deliveries.due(now, PageRequest.of(0, limit)).map(::view)

    @Transactional(readOnly = true)
    override fun inbox(userId: String, from: Instant?, to: Instant?, limit: Int): List<Delivery> =
        deliveries.inbox(userId, from ?: Instant.EPOCH, to ?: FAR_FUTURE, PageRequest.of(0, limit)).map(::view)

    @Transactional
    override fun deleteOlderThan(before: Instant, limit: Int): Int = deliveries.deleteOlderThan(before, limit)

    private fun view(r: DeliveryRow) = Delivery(r.id, Channel.valueOf(r.channel), r.templateCode, r.severity, r.rendered,
        DeliveryStatus.valueOf(r.status), r.attempts, r.createdAt)

    private companion object {
        val FAR_FUTURE: Instant = Instant.parse("9999-01-01T00:00:00Z")
    }
}

@Repository
class JpaHealthStates(private val states: HealthStateRepository) : HealthStates {
    /** An older version never overrides a newer one (07 B7 버전 비교). The first sight of a key counts as a change unless UP. */
    @Transactional
    override fun changed(key: String, status: String, version: Long): Boolean {
        val row = states.findById(key).orElse(null)
        if (row == null) {
            states.save(HealthStateRow(key, status, version))
            return status != "UP"
        }
        if (version <= row.aggregateVersion) return false
        val moved = row.status != status
        row.status = status
        row.aggregateVersion = version
        return moved
    }
}
