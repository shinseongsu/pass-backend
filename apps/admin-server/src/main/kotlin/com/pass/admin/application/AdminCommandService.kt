package com.pass.admin.application

import com.pass.admin.application.port.OtpCheck
import com.pass.admin.application.port.TargetFailure
import com.pass.admin.domain.AdminAction
import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.AuditPhase
import com.pass.admin.domain.AuditResult
import com.pass.core.UuidV7
import com.pass.support.logging.TraceIds
import io.micrometer.core.instrument.MeterRegistry
import java.time.Clock
import java.time.temporal.ChronoUnit
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service

/** What the operator asked. [request] = allow-listed fields as strings (never [otp]). */
data class AdminCommand(
    val action: AdminAction, val operatorId: String, val clientIpMasked: String, val reason: String, val targetId: String?,
    val environment: String?, val request: Map<String, String>, val otp: String?,
)

data class CommandOutcome(val operationId: String, val result: AuditResult, val answer: Map<String, Any?>)

/**
 * 조작 처리 순서 (02 6.3): reason → OTP present when needed (428, no audit) → REQUESTED line (no line = no action, 503)
 * → OTP check with auth → the one call to the target (never repeated) → COMPLETED line. Every attempt that got as far as
 * REQUESTED ends with a COMPLETED line, also when the OTP was wrong, the target failed or anything unexpected was thrown
 * (then `UNKNOWN` + `INTERNAL_ERROR`). Pairs left open anyway (the server stopped in between) are counted by
 * [AuditChainService] (`pass_admin_audit_incomplete`).
 */
@Service
class AdminCommandService(
    private val audit: AuditWriter,
    private val otp: OtpCheck,
    private val log: AdminLog,
    private val meters: MeterRegistry,
    private val clock: Clock,
) {
    fun run(command: AdminCommand, call: () -> Map<String, Any?>): CommandOutcome {
        val reason = command.reason.trim()
        if (reason.isEmpty() || reason.length > MAX_REASON) throw AdminRefusal.reason()
        if (command.action.otp && command.otp.isNullOrBlank()) {
            log.info("admin.stepup.required", "required", "action" to command.action.name, "operatorId" to command.operatorId)
            throw AdminRefusal.otpRequired()
        }
        val operationId = UuidV7.next().toString()
        val requested = line(command, operationId, reason, AuditPhase.REQUESTED, AuditResult.REQUESTED, null, null)
        try { audit.write(requested) } catch (failure: DataAccessException) {
            log.error("admin.action.failed", "failed", "action" to command.action.name, "errorClass" to "AUDIT_UNAVAILABLE")
            throw AdminRefusal.auditUnavailable()
        }
        log.info("admin.action.requested", "requested", "action" to command.action.name, "operationId" to operationId,
            "operatorId" to command.operatorId, "targetId" to command.targetId)
        if (command.action.otp) confirmOtp(command, operationId, reason)
        val answer = try { call() } catch (failure: TargetFailure) {
            val (result, refusal) = TargetAnswers.refusal(failure)
            complete(command, operationId, reason, result, refusal.code, null)
            throw refusal
        } catch (failure: RuntimeException) {
            // Anything else (an unreadable 2xx body, a bug): the call may have happened, so the pair still closes (아키텍처 Q-2).
            log.error("admin.action.failed", "failed", "action" to command.action.name, "operationId" to operationId,
                "errorClass" to failure.javaClass.simpleName)
            complete(command, operationId, reason, AuditResult.UNKNOWN, INTERNAL_ERROR, null)
            throw failure
        }
        complete(command, operationId, reason, AuditResult.SUCCEEDED, null, TargetAnswers.summary(answer))
        return CommandOutcome(operationId, AuditResult.SUCCEEDED, answer)
    }

    private fun confirmOtp(command: AdminCommand, operationId: String, reason: String) {
        val refusal = try { otp.confirm(command.otp!!); null } catch (refused: AdminRefusal) { refused } catch (failure: RuntimeException) {
            // auth did not answer, or answered something unreadable: not confirmed, and the pair still closes (아키텍처 Q-2).
            AdminRefusal.authUnavailable()
        } ?: return
        val result = if (refusal.status == 503) AuditResult.FAILED else AuditResult.REJECTED
        log.warn("admin.stepup.rejected", "rejected", "action" to command.action.name, "operationId" to operationId, "errorCode" to refusal.code)
        complete(command, operationId, reason, result, refusal.code, null)
        throw refusal
    }

    private fun complete(command: AdminCommand, operationId: String, reason: String, result: AuditResult, errorCode: String?,
                         after: Map<String, String>?) {
        meters.counter("pass_admin_actions_total", "action", command.action.name, "result", result.name).increment()
        val event = if (result == AuditResult.SUCCEEDED) "admin.action.completed" else "admin.action.failed"
        try {
            audit.write(line(command, operationId, reason, AuditPhase.COMPLETED, result, errorCode, after))
        } catch (failure: DataAccessException) {
            // The action already happened (or not); only its second line is missing. Loud, never silent.
            log.error("admin.audit.complete_failed", "failed", "action" to command.action.name, "operationId" to operationId,
                "auditResult" to result.name, "errorClass" to failure.javaClass.simpleName)
        }
        log.info(event, result.name.lowercase(), "action" to command.action.name, "operationId" to operationId, "errorCode" to errorCode)
    }

    private fun line(command: AdminCommand, operationId: String, reason: String, phase: AuditPhase, result: AuditResult, errorCode: String?,
                     after: Map<String, String>?) = AuditLine(
        operationId, phase, command.action.name, command.action.targetServer, command.action.targetType, command.operatorId, command.targetId, command.environment, reason,
        command.request.takeIf { it.isNotEmpty() }, after, result, errorCode, if (command.action.otp) STEP_UP_OTP else null,
        command.clientIpMasked, TraceIds.current(), clock.instant().truncatedTo(ChronoUnit.MICROS),
    )

    private companion object {
        const val MAX_REASON = 200
        const val STEP_UP_OTP = "OTP"
        const val INTERNAL_ERROR = "INTERNAL_ERROR"
    }
}
