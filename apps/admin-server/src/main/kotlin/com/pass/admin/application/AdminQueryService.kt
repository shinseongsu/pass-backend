package com.pass.admin.application

import com.pass.admin.application.port.AdminTargets
import com.pass.admin.application.port.AuditStore
import com.pass.admin.application.port.TargetFailure
import com.pass.admin.domain.ChainedLine
import java.time.Instant
import org.springframework.stereotype.Service

/**
 * The admin screen's reads that combine or filter (아키텍처 Q-15): the controllers only shape requests and answers.
 * Reads that pass one server's answer through unchanged stay with [AdminTargets].
 */
@Service
class AdminQueryService(private val targets: AdminTargets, private val audit: AuditStore) {
    /** The switches and how many orders are still UNKNOWN (null when trade did not answer; shown, never blocking, 05 6-9). */
    fun killSwitchBoard(): Map<String, Any?> {
        val unknown = try { targets.unknownOrders()["count"] } catch (_: TargetFailure) { null }
        return linkedMapOf("switches" to targets.killSwitch(), "unknownOrders" to unknown)
    }

    fun auditLines(from: Instant?, to: Instant?, action: String?, limit: Int): List<ChainedLine> =
        audit.recent(from, to, action?.takeIf { it.isNotBlank() }, limit.coerceIn(1, MAX_AUDIT))

    private companion object {
        const val MAX_AUDIT = 200
    }
}
