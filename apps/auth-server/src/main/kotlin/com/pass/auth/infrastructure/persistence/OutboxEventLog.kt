package com.pass.auth.infrastructure.persistence

import com.pass.auth.application.port.EventLog
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.AuthTopics
import com.pass.contracts.event.AuthUserPayload
import com.pass.support.kafka.OutboxWriter
import java.time.Instant
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.json.JsonMapper

/**
 * Events into the outbox in the caller's transaction (01-공통-인프라.md 4.4, support-kafka). Security events are also
 * kept in `security_event`, which is never cleaned (the outbox is, after 7 days).
 */
@Component
class OutboxEventLog(
    private val securityEvents: SecurityEventRepository,
    private val outbox: OutboxWriter,
    private val mapper: JsonMapper,
) : EventLog {
    @Transactional
    override fun security(payload: AuthSecurityPayload, occurredAt: Instant) {
        // auth.security has no per-user counter; the version is the event time in milliseconds (02 7.1).
        val envelope = outbox.envelope(payload.type.eventType, payload.userId ?: "unknown", occurredAt.toEpochMilli(), payload, occurredAt)
        outbox.append(AuthTopics.SECURITY, "user", envelope)
        securityEvents.save(SecurityEventRecord(envelope.eventId, payload.userId, payload.type.name, mapper.writeValueAsString(payload),
            envelope.traceId ?: "", occurredAt))
    }

    @Transactional
    override fun user(payload: AuthUserPayload, version: Long, occurredAt: Instant) {
        outbox.append(AuthTopics.USER, "user", outbox.envelope(payload.type.eventType, payload.userId, version, payload, occurredAt))
    }
}
