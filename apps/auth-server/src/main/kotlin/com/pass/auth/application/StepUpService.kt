package com.pass.auth.application

import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.RevokeReason
import com.pass.auth.application.port.SessionStore
import com.pass.auth.application.port.StepUpGrant
import com.pass.auth.application.port.StepUpTokens
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.OpaqueToken
import java.time.Clock
import java.time.Duration
import java.time.Instant
import org.slf4j.event.Level
import org.springframework.stereotype.Service

data class IssuedStepUp(val stepUpToken: String, val expiresAt: Instant)

/**
 * The customer's one-time step-up (02 6.2 `POST /api/v1/auth/step-up`, 1회용 2분): the password typed again for one
 * risky action on one target. First purpose: `STRATEGY_ENABLE` (사용자 결정 2026-12-13, 07 A6) — the token names the
 * strategy, so it cannot turn on another one. The server that does the action consumes it ([consume], GETDEL, once).
 * Five wrong passwords in 15 minutes end the session (02 5장 `auth:stepup-fail:{sid}`).
 */
@Service
class StepUpService(
    private val accounts: UserAccounts,
    private val hasher: PasswordHasher,
    private val counters: Counters,
    private val tokens: StepUpTokens,
    private val sessions: SessionStore,
    private val clock: Clock,
) {
    fun issue(principal: Principal, password: String, purpose: String, target: String): IssuedStepUp {
        check(purpose, target)
        // T-6 (사용자 결정 2026-12-13): an account without a password confirms by logging in with its social account again.
        val credential = accounts.credential(principal.userId)
            ?: throw AuthFailure.badRequest("SOCIAL_REAUTH_REQUIRED", "비밀번호가 없는 계정은 소셜 로그인을 다시 해서 확인해 주세요.")
        val failKey = FAIL + principal.sessionId
        if (!hasher.matches(password, credential.passwordHash)) {
            val failed = counters.increment(failKey, FAIL_WINDOW)
            AuthLog.event("auth.stepup.failed", "rejected", Level.WARN, "userId" to principal.userId, "purpose" to purpose, "failedCount" to failed)
            if (failed >= MAX_FAILURES) {
                sessions.revoke(principal.sessionId, RevokeReason.LOGOUT)
                counters.delete(failKey)
                AuthLog.event("auth.session.revoked", "ok", Level.WARN, "userId" to principal.userId, "reason" to "STEP_UP_FAILED",
                    "sessionId" to principal.sessionId.take(8))
                throw AuthFailure.sessionRevoked()
            }
            throw AuthFailure(401, "STEP_UP_FAILED", "비밀번호가 맞지 않습니다.")
        }
        counters.delete(failKey)
        return grant(principal.userId, principal.sessionId, purpose, target, "PASSWORD")
    }

    /** The action and target a one-time token may name; 400 otherwise (checked before a social round trip starts too). */
    fun check(purpose: String?, target: String?) {
        if (purpose !in PURPOSES || target?.matches(TARGET) != true) throw AuthFailure.badRequest("STEP_UP_INVALID_REQUEST", "확인할 작업이 올바르지 않습니다.")
    }

    /** T-6: the same one-time token after the user logged in again with a social account linked to them ([via] = provider). */
    fun grant(userId: String, sessionId: String, purpose: String, target: String, via: String): IssuedStepUp {
        check(purpose, target)
        val raw = OpaqueToken.generate()
        tokens.save(OpaqueToken.hash(raw), StepUpGrant(userId, sessionId, purpose, target), TTL)
        AuthLog.event("auth.stepup.issued", "ok", fields = arrayOf("userId" to userId, "purpose" to purpose, "via" to via))
        return IssuedStepUp(raw, clock.instant().plus(TTL))
    }

    /** True once for a token issued to [userId] for [purpose] on [target]; the token is gone after any call. */
    fun consume(userId: String?, token: String, purpose: String, target: String): Boolean {
        if (userId == null || token.isBlank() || token.length > 128) return false
        val grant = tokens.take(OpaqueToken.hash(token)) ?: return false
        val valid = grant.userId == userId && grant.purpose == purpose && grant.target == target
        AuthLog.event("auth.stepup.consumed", if (valid) "ok" else "rejected", if (valid) Level.INFO else Level.WARN,
            "userId" to userId, "purpose" to purpose)
        return valid
    }

    private companion object {
        val PURPOSES = setOf("STRATEGY_ENABLE")
        val TARGET = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
        val TTL: Duration = Duration.ofMinutes(2)
        val FAIL_WINDOW: Duration = Duration.ofMinutes(15)
        const val FAIL = "auth:stepup-fail:"
        const val MAX_FAILURES = 5L
    }
}
