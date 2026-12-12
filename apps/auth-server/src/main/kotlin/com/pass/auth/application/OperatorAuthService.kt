package com.pass.auth.application

import com.pass.auth.application.port.AccessTokenIssuer
import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.IssuedToken
import com.pass.auth.application.port.OperatorSession
import com.pass.auth.application.port.OperatorSessions
import com.pass.auth.application.port.Operators
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.SecretBox
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.OperatorAccount
import com.pass.auth.domain.OperatorStatus
import com.pass.auth.domain.Totp
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.SecurityEventType
import com.pass.core.UuidV7
import com.pass.support.authtoken.TokenAudience
import com.pass.support.authtoken.TokenCheck
import java.time.Clock
import java.time.Duration
import java.time.Instant
import org.slf4j.event.Level
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class OperatorView(val id: String, val loginId: String, val displayName: String, val roles: List<String>)

data class OperatorLogin(val operator: OperatorView, val access: IssuedToken, val session: OperatorSession, val idleUntil: Instant)

/**
 * Operator login: ID + password + OTP, all three every time (09-회원-가상계좌.md 16장). The answer never says which
 * of the three was wrong. 30 idle minutes or 8 hours end the session; refreshing cannot go past 8 hours.
 */
@Service
class OperatorAuthService(
    private val operators: Operators,
    private val sessions: OperatorSessions,
    private val hasher: PasswordHasher,
    private val box: SecretBox,
    private val counters: Counters,
    private val tokens: AccessTokenIssuer,
    private val events: EventLog,
    private val clock: Clock,
) {
    @Transactional(noRollbackFor = [AuthFailure::class])
    fun login(loginId: String, password: String, otp: String, client: ClientNetwork): OperatorLogin {
        val now = clock.instant()
        val operator = operators.byLoginId(loginId.trim())
        if (operator == null || operator.status == OperatorStatus.DISABLED) {
            hasher.burn(password)
            AuthLog.event("auth.operator.login_failed", "rejected", Level.WARN, "reason" to "invalid_credentials")
            throw invalid()
        }
        if (operator.status == OperatorStatus.LOCKED) {
            AuthLog.event("auth.operator.login_failed", "rejected", Level.WARN, "reason" to "locked", "operatorId" to operator.id)
            throw AuthFailure(423, "ACCOUNT_LOCKED", "로그인 실패가 많아 잠겼습니다. 서버에서 잠금을 풀어야 합니다.")
        }
        val passwordOk = hasher.matches(password, operator.passwordHash)
        val step = Totp.matchingStep(box.open(operator.totpSecretEnc), otp.trim(), now.epochSecond)
        // A code works once: a second use inside its 90-second window counts as a failure. It is spent only by a
        // complete login, so a typo in the password does not make the operator wait for the next code.
        val fresh = passwordOk && step != null && counters.increment("auth:op-otp-used:${operator.id}:$step", OTP_MEMORY) == 1L
        if (!passwordOk || !fresh) throw failed(operator, client, now)
        operator.succeeded(now)
        operators.save(operator)
        val session = OperatorSession(UuidV7.next().toString(), operator.id, now, now.plus(ABSOLUTE))
        sessions.create(session, IDLE)
        events.security(event(SecurityEventType.OPERATOR_LOGIN_SUCCEEDED, operator.id, client), now)
        AuthLog.event("auth.operator.login_succeeded", "ok", fields = arrayOf("operatorId" to operator.id))
        return OperatorLogin(view(operator), issue(operator, session.sessionId, now), session, minOf(now.plus(IDLE), session.absoluteExpiresAt))
    }

    /** The logged-in operator. Every admin page asks this, which also counts as activity. */
    fun current(token: String?): OperatorLogin {
        val now = clock.instant()
        val claims = (token?.let { tokens.check(it, now, TokenAudience.ADMIN) } as? TokenCheck.Valid)?.claims ?: throw AuthFailure.unauthenticated()
        return resume(claims.sessionId, claims.subject, now, reissue = false)
    }

    /** A new access token for a live session, also from an expired token (the session in Redis is what counts). */
    fun refresh(token: String?): OperatorLogin {
        val now = clock.instant()
        val claims = when (val check = token?.let { tokens.check(it, now, TokenAudience.ADMIN) }) {
            is TokenCheck.Valid -> check.claims
            is TokenCheck.Expired -> check.claims
            else -> throw AuthFailure.unauthenticated()
        }
        return resume(claims.sessionId, claims.subject, now, reissue = true)
    }

    fun logout(token: String?) {
        val now = clock.instant()
        val claims = when (val check = token?.let { tokens.check(it, now, TokenAudience.ADMIN) }) {
            is TokenCheck.Valid -> check.claims
            is TokenCheck.Expired -> check.claims
            else -> return
        }
        sessions.revoke(claims.sessionId)
        events.security(AuthSecurityPayload(SecurityEventType.OPERATOR_LOGGED_OUT, claims.subject, SecurityEventType.OPERATOR_LOGGED_OUT.severity,
            null, sessionId = claims.sessionId), now)
    }

    private fun resume(sessionId: String, operatorId: String, now: Instant, reissue: Boolean): OperatorLogin {
        val session = sessions.find(sessionId)?.takeIf { it.operatorId == operatorId } ?: throw AuthFailure(401, "SESSION_EXPIRED", "로그인이 만료되었습니다. 다시 로그인해 주세요.")
        val operator = operators.byId(operatorId)?.takeIf { it.status == OperatorStatus.ACTIVE }
        if (operator == null || !sessions.touch(sessionId, IDLE, now)) {
            sessions.revoke(sessionId)
            throw AuthFailure(401, "SESSION_EXPIRED", "로그인이 만료되었습니다. 다시 로그인해 주세요.")
        }
        val access = if (reissue) issue(operator, sessionId, now) else IssuedToken("", now)
        return OperatorLogin(view(operator), access, session, minOf(now.plus(IDLE), session.absoluteExpiresAt))
    }

    private fun failed(operator: OperatorAccount, client: ClientNetwork, now: Instant): AuthFailure {
        val locked = operator.failed()
        operators.save(operator)
        events.security(event(SecurityEventType.OPERATOR_LOGIN_FAILED, operator.id, client).copy(failedCount = operator.failedCount), now)
        AuthLog.event("auth.operator.login_failed", "rejected", Level.WARN, "operatorId" to operator.id, "failedCount" to operator.failedCount)
        if (!locked) return invalid()
        events.security(event(SecurityEventType.OPERATOR_LOCKED, operator.id, client), now)
        return AuthFailure(423, "ACCOUNT_LOCKED", "로그인 실패가 많아 잠겼습니다. 서버에서 잠금을 풀어야 합니다.")
    }

    private fun invalid() = AuthFailure(401, "INVALID_CREDENTIALS", "운영자 ID, 비밀번호 또는 OTP 번호가 맞지 않습니다.")

    private fun issue(operator: OperatorAccount, sessionId: String, now: Instant) =
        tokens.issue(operator.id, sessionId, operator.roleList, now, TokenAudience.ADMIN)

    private fun event(type: SecurityEventType, operatorId: String, client: ClientNetwork) =
        AuthSecurityPayload(type, operatorId, type.severity, client.ipMasked)

    private fun view(operator: OperatorAccount) = OperatorView(operator.id, operator.loginId, operator.displayName, operator.roleList)

    companion object {
        val IDLE: Duration = Duration.ofMinutes(30)
        val ABSOLUTE: Duration = Duration.ofHours(8)
        private val OTP_MEMORY: Duration = Duration.ofSeconds(120)
    }
}
