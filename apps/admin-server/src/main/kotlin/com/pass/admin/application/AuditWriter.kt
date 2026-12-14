package com.pass.admin.application

import com.pass.admin.application.port.AuditEvents
import com.pass.admin.application.port.AuditStore
import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.AuditPhase
import com.pass.admin.domain.ChainedLine
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * One audit line and its `admin.audit` outbox row in one transaction (02 8장): both exist, or neither. A customer lookup's
 * `READ` line has no event (02 6.3.1): read reasons and member IDs do not travel to the data platform.
 */
@Service
class AuditWriter(private val store: AuditStore, private val events: AuditEvents) {
    @Transactional
    fun write(line: AuditLine): ChainedLine = store.append(line).also { if (line.phase != AuditPhase.READ) events.written(it) }
}
