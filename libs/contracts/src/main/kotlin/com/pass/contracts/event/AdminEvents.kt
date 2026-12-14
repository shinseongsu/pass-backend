package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonInclude
import java.time.Instant

/** Topic owned by admin-server (02-입구-인증-관리.md 7.2). */
object AdminTopics {
    const val AUDIT = "admin.audit"
}

object AdminEventTypes {
    const val REQUESTED = "admin.audit.requested"
    const val COMPLETED = "admin.audit.completed"
}

/**
 * `admin.audit` (02 7.2): one operator action, two events. Key = `aggregateId` = [operationId]; `aggregateVersion` is 1 for
 * REQUESTED and 2 for COMPLETED. [actorOperatorId] is an operator (09 16장), never a customer. [request] and
 * [after] (the target's answer, summarised) carry only allow-listed fields as strings; OTP numbers and passwords are never in it.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
data class AdminAuditPayload(
    val operationId: String,
    /** REQUESTED, COMPLETED. */
    val phase: String,
    val action: String,
    val actorOperatorId: String,
    val targetServer: String,
    val targetType: String,
    val targetId: String?,
    val reason: String?,
    val request: Map<String, String>?,
    val after: Map<String, String>?,
    /** REQUESTED, SUCCEEDED, FAILED, REJECTED, UNKNOWN. */
    val result: String,
    val errorCode: String?,
    /** `OTP` when the operator typed the OTP again for this action. */
    val stepUp: String?,
    val clientIpMasked: String,
    val occurredAt: Instant,
)
