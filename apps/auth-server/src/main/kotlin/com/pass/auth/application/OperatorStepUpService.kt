package com.pass.auth.application

import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.Operators
import com.pass.auth.application.port.SecretBox
import com.pass.auth.domain.OperatorStatus
import com.pass.auth.domain.Totp
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.SecurityEventType
import java.time.Clock
import java.time.Duration
import org.slf4j.event.Level
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * The OTP typed again for a risky admin action (09-회원-가상계좌.md 16장 "위험 조작 재확인", 02 6.3). admin-server asks with
 * the operator as the signed user. A number works once, shared with login (`auth:op-otp-used:*`), so a code seen on the
 * screen cannot be replayed for a second action. Wrong numbers count like failed logins: five lock the operator.
 */
@Service
class OperatorStepUpService(
    private val operators: Operators,
    private val box: SecretBox,
    private val counters: Counters,
    private val events: EventLog,
    private val clock: Clock,
) {
    @Transactional(noRollbackFor = [AuthFailure::class])
    fun confirm(operatorId: String?, otp: String) {
        val now = clock.instant()
        val operator = operatorId?.let(operators::byId) ?: throw AuthFailure.unauthenticated()
        if (operator.status == OperatorStatus.LOCKED) throw locked()
        if (operator.status != OperatorStatus.ACTIVE) throw AuthFailure.unauthenticated()
        val step = Totp.matchingStep(box.open(operator.totpSecretEnc), otp.trim(), now.epochSecond)
        if (step != null && counters.increment("auth:op-otp-used:${operator.id}:$step", OTP_MEMORY) == 1L) {
            if (operator.failedCount > 0) {
                operator.clearFailures()
                operators.save(operator)
            }
            AuthLog.event("auth.operator.stepup_confirmed", "ok", fields = arrayOf("operatorId" to operator.id))
            return
        }
        val nowLocked = operator.failed()
        operators.save(operator)
        events.security(AuthSecurityPayload(SecurityEventType.STEP_UP_FAILED, operator.id, SecurityEventType.STEP_UP_FAILED.severity, null,
            failedCount = operator.failedCount, purpose = PURPOSE), now)
        AuthLog.event("auth.operator.stepup_failed", "rejected", Level.WARN, "operatorId" to operator.id, "failedCount" to operator.failedCount)
        if (nowLocked) {
            events.security(AuthSecurityPayload(SecurityEventType.OPERATOR_LOCKED, operator.id, SecurityEventType.OPERATOR_LOCKED.severity, null), now)
            throw locked()
        }
        throw AuthFailure(403, "STEP_UP_INVALID", "OTP 번호가 맞지 않습니다.")
    }

    private fun locked() = AuthFailure(423, "ACCOUNT_LOCKED", "로그인 실패가 많아 잠겼습니다. 서버에서 잠금을 풀어야 합니다.")

    private companion object {
        const val PURPOSE = "OPERATOR_ACTION"
        val OTP_MEMORY: Duration = Duration.ofSeconds(120)
    }
}
