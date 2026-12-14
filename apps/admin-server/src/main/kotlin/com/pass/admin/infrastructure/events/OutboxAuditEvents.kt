package com.pass.admin.infrastructure.events

import com.pass.admin.application.port.AuditEvents
import com.pass.admin.domain.AuditPhase
import com.pass.admin.domain.ChainedLine
import com.pass.contracts.event.AdminAuditPayload
import com.pass.contracts.event.AdminEventTypes
import com.pass.contracts.event.AdminTopics
import com.pass.support.kafka.OutboxWriter
import org.springframework.stereotype.Component

/** `admin.audit` (02 7.2): key = operation ID, version 1 = REQUESTED, 2 = COMPLETED. Same transaction as the audit line. */
@Component
class OutboxAuditEvents(private val outbox: OutboxWriter) : AuditEvents {
    override fun written(line: ChainedLine) {
        val audit = line.line
        val completed = audit.phase == AuditPhase.COMPLETED
        val payload = AdminAuditPayload(audit.operationId, audit.phase.name, audit.action, audit.actorOperatorId, audit.targetServer,
            audit.targetType, audit.targetId, audit.reason, audit.request, audit.after, audit.result.name, audit.errorCode, audit.stepUp,
            audit.clientIpMasked, audit.occurredAt)
        val envelope = outbox.envelope(if (completed) AdminEventTypes.COMPLETED else AdminEventTypes.REQUESTED, audit.operationId,
            if (completed) 2L else 1L, payload, audit.occurredAt, audit.environment)
        outbox.append(AdminTopics.AUDIT, AdminTopics.AUDIT, envelope)
    }
}
