package com.pass.auth.application

import com.pass.auth.application.port.AccessTokenIssuer
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.IssuedToken
import com.pass.auth.application.port.RevokeReason
import com.pass.auth.application.port.Rotation
import com.pass.auth.application.port.SessionRecord
import com.pass.auth.application.port.SessionStore
import com.pass.auth.domain.AppUser
import com.pass.auth.domain.OpaqueToken
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.SecurityEventType
import com.pass.core.UuidV7
import com.pass.support.authtoken.TokenCheck
import java.time.Clock
import java.time.Instant
import org.slf4j.event.Level
import org.springframework.stereotype.Service

/** Who is calling, taken from a valid access token. */
data class Principal(val userId: String, val sessionId: String)

/** A new or refreshed session. [refreshToken] is null when the browser should keep the one it has. */
data class OpenedSession(val session: SessionRecord, val access: IssuedToken, val refreshToken: String?)

data class LoginResult(val user: AppUser, val opened: OpenedSession, val device: DeviceLogin)

/**
 * Sessions in Redis and the access/refresh token pair (02-입구-인증-관리.md 5.2, 6.2).
 * Refresh tokens rotate on every use; an old one coming back after the grace window means theft and ends the session.
 */
@Service
class SessionService(
    private val store: SessionStore,
    private val tokens: AccessTokenIssuer,
    private val events: EventLog,
    private val settings: AuthSettings,
    private val clock: Clock,
) {
    fun open(user: AppUser, deviceId: String, now: Instant): OpenedSession {
        val session = SessionRecord(UuidV7.next().toString(), user.id, user.roleList, deviceId, now, now.plus(settings.session.absoluteTtl))
        val refresh = OpaqueToken.generate()
        store.create(session, OpaqueToken.hash(refresh), settings.session.refreshTtl)
        return OpenedSession(session, tokens.issue(user.id, session.sessionId, session.roles, now), refresh)
    }

    fun refresh(rawRefresh: String?): OpenedSession {
        if (rawRefresh.isNullOrBlank() || rawRefresh.length > MAX_TOKEN_LENGTH) throw AuthFailure.refreshInvalid()
        val now = clock.instant()
        val next = OpaqueToken.generate()
        return when (val rotation = store.rotate(OpaqueToken.hash(rawRefresh), OpaqueToken.hash(next), now, settings.session.refreshTtl, settings.session.reuseGrace)) {
            is Rotation.Rotated -> opened(rotation.session, now, next).also {
                AuthLog.event("auth.refresh.rotated", "ok", fields = arrayOf("userId" to it.session.userId))
            }
            is Rotation.Grace -> opened(rotation.session, now, null)
            is Rotation.Reused -> {
                val userId = store.find(rotation.sessionId)?.userId
                store.revoke(rotation.sessionId, RevokeReason.REUSE)
                events.security(AuthSecurityPayload(SecurityEventType.REFRESH_TOKEN_REUSED, userId, SecurityEventType.REFRESH_TOKEN_REUSED.severity,
                    null, sessionId = rotation.sessionId), now)
                AuthLog.event("auth.refresh.reuse_detected", "revoked", Level.WARN, "userId" to userId, "sessionId" to rotation.sessionId.take(8))
                throw AuthFailure.sessionRevoked()
            }
            Rotation.Unknown -> throw AuthFailure.refreshInvalid()
        }
    }

    /** The caller of a logged-in request, or a 401. The gateway checked the same token; this keeps auth self-contained. */
    fun authenticate(accessToken: String?): Principal {
        val check = accessToken?.let { tokens.check(it, clock.instant()) }
        val claims = (check as? TokenCheck.Valid)?.claims ?: throw AuthFailure.unauthenticated()
        store.find(claims.sessionId) ?: throw AuthFailure.unauthenticated()
        return Principal(claims.subject, claims.sessionId)
    }

    fun current(principal: Principal): SessionRecord = store.find(principal.sessionId) ?: throw AuthFailure.unauthenticated()

    /** Logout works with either cookie, even when the access token has already expired. */
    fun logout(rawRefresh: String?, accessToken: String?) {
        val fromRefresh = rawRefresh?.takeIf { it.length <= MAX_TOKEN_LENGTH }?.let { store.sessionIdForRefresh(OpaqueToken.hash(it)) }
        val fromAccess = accessToken?.let { tokens.check(it, clock.instant()) }?.let {
            when (it) {
                is TokenCheck.Valid -> it.claims.sessionId
                is TokenCheck.Expired -> it.claims.sessionId
                else -> null
            }
        }
        val sessionId = fromRefresh ?: fromAccess ?: return
        store.revoke(sessionId, RevokeReason.LOGOUT)
        AuthLog.event("auth.session.revoked", "ok", fields = arrayOf("reason" to RevokeReason.LOGOUT.name, "sessionId" to sessionId.take(8)))
    }

    fun revokeAll(userId: String, reason: RevokeReason, keep: String?) {
        val now = clock.instant()
        store.sessionsOf(userId).filter { it != keep }.forEach { sessionId ->
            store.revoke(sessionId, reason)
            if (reason != RevokeReason.LOGOUT) {
                events.security(AuthSecurityPayload(SecurityEventType.SESSION_REVOKED, userId, SecurityEventType.SESSION_REVOKED.severity,
                    null, sessionId = sessionId, reason = reason.name), now)
            }
            AuthLog.event("auth.session.revoked", "ok", fields = arrayOf("userId" to userId, "reason" to reason.name, "sessionId" to sessionId.take(8)))
        }
    }

    private fun opened(session: SessionRecord, now: Instant, refresh: String?) =
        OpenedSession(session, tokens.issue(session.userId, session.sessionId, session.roles, now), refresh)

    private companion object {
        const val MAX_TOKEN_LENGTH = 128
    }
}
