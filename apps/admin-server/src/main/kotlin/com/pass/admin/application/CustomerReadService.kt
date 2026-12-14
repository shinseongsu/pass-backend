package com.pass.admin.application

import com.pass.admin.application.port.OperatorRoles
import com.pass.admin.application.port.OtpCheck
import com.pass.admin.application.port.TargetFailure
import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.AuditPhase
import com.pass.admin.domain.AuditResult
import com.pass.admin.domain.ReadKind
import com.pass.admin.domain.ReadPolicy
import com.pass.core.UuidV7
import com.pass.support.logging.TraceIds
import io.micrometer.core.instrument.MeterRegistry
import java.time.Clock
import java.time.temporal.ChronoUnit
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service

/** One lookup the operator asked for. [conditions] = allow-listed search values as strings (emails already masked). */
data class ReadRequest(
    val kind: ReadKind, val operatorId: String, val clientIpMasked: String, val reason: String, val targetId: String?,
    val conditions: Map<String, String>, val otp: String? = null,
)

/** What a target answered, and whom it was about ([subjects] = member IDs, for the access record). */
data class ReadAnswer(val body: Map<String, Any?>, val subjects: Collection<String>, val count: Int, val more: Boolean = false)

/**
 * 고객 조회 처리 (02 6.3.1): reason → OTP present when needed (428, no line) → role → OTP check → the target's read →
 * **one** `READ` audit line → the answer. Data the line could not be written for is never shown (503). A failed read leaves
 * its one line too (FAILED·REJECTED·UNKNOWN), so every attempt to see a customer is on record.
 */
@Service
class CustomerReadService(
    private val audit: AuditWriter,
    private val otp: OtpCheck,
    private val roles: OperatorRoles,
    private val log: AdminLog,
    private val meters: MeterRegistry,
    private val clock: Clock,
) {
    fun read(request: ReadRequest, call: () -> ReadAnswer): Map<String, Any?> {
        val reason = request.reason.trim()
        if (reason.isEmpty() || reason.length > MAX_REASON) throw AdminRefusal.reason()
        if (request.kind.otp && request.otp.isNullOrBlank()) throw AdminRefusal.otpRequired()
        val readId = UuidV7.next().toString()
        if (!ReadPolicy.allows(roles.of(request.operatorId), request.kind)) refuse(request, readId, reason, AdminRefusal.readNotAllowed())
        if (request.kind.otp) confirmOtp(request, readId, reason)
        val answer = try { call() } catch (failure: TargetFailure) {
            val (result, refusal) = TargetAnswers.refusal(failure)
            finish(request, readId, reason, result, refusal.code, null)
            throw refusal
        } catch (failure: RuntimeException) {
            finish(request, readId, reason, AuditResult.UNKNOWN, INTERNAL_ERROR, null)
            throw failure
        }
        val subjects = answer.subjects.filter { it.isNotBlank() }.distinct()
        val after = linkedMapOf("count" to answer.count.toString(), "more" to answer.more.toString())
        if (subjects.isNotEmpty()) after["subjects"] = subjects.take(MAX_SUBJECTS).joinToString(",")
        if (!finish(request, readId, reason, AuditResult.SUCCEEDED, null, after)) throw AdminRefusal.readAuditUnavailable()
        return linkedMapOf<String, Any?>("readId" to readId) + answer.body
    }

    private fun confirmOtp(request: ReadRequest, readId: String, reason: String) {
        val refusal = try { otp.confirm(request.otp!!); null } catch (refused: AdminRefusal) { refused } catch (_: RuntimeException) {
            AdminRefusal.authUnavailable()
        } ?: return
        log.warn("admin.stepup.rejected", "rejected", "read" to request.kind.name, "readId" to readId, "errorCode" to refusal.code)
        refuse(request, readId, reason, refusal)
    }

    private fun refuse(request: ReadRequest, readId: String, reason: String, refusal: AdminRefusal): Nothing {
        finish(request, readId, reason, if (refusal.status == 503) AuditResult.FAILED else AuditResult.REJECTED, refusal.code, null)
        throw refusal
    }

    /** Writes the one line; false when it could not be written (the caller then shows nothing). */
    private fun finish(request: ReadRequest, readId: String, reason: String, result: AuditResult, errorCode: String?,
                       after: Map<String, String>?): Boolean {
        meters.counter("pass_admin_reads_total", "kind", request.kind.name, "result", result.name).increment()
        val line = AuditLine(readId, AuditPhase.READ, request.kind.name, request.kind.targetServer, request.kind.targetType,
            request.operatorId, request.targetId, null, reason, request.conditions.takeIf { it.isNotEmpty() }, after, result, errorCode,
            if (request.kind.otp) STEP_UP_OTP else null, request.clientIpMasked, TraceIds.current(),
            clock.instant().truncatedTo(ChronoUnit.MICROS))
        val written = try { audit.write(line); true } catch (failure: DataAccessException) {
            log.error("admin.read.failed", "failed", "read" to request.kind.name, "readId" to readId, "errorClass" to "AUDIT_UNAVAILABLE")
            false
        }
        // IDs, kinds, counts and codes only: never the reason text, a search value or any customer data.
        if (result == AuditResult.SUCCEEDED) {
            log.info("admin.read.completed", "ok", "read" to request.kind.name, "readId" to readId, "operatorId" to request.operatorId,
                "targetId" to request.targetId, "count" to after?.get("count"))
        } else {
            log.warn("admin.read.failed", result.name.lowercase(), "read" to request.kind.name, "readId" to readId,
                "operatorId" to request.operatorId, "errorCode" to errorCode)
        }
        return written
    }

    private companion object {
        const val MAX_REASON = 200
        const val MAX_SUBJECTS = 100
        const val STEP_UP_OTP = "OTP"
        const val INTERNAL_ERROR = "INTERNAL_ERROR"
    }
}
