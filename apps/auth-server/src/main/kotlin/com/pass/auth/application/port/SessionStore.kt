package com.pass.auth.application.port

import java.time.Duration
import java.time.Instant

/** One login session (Redis `auth:session:{sid}`, 02-입구-인증-관리.md 5.2). */
data class SessionRecord(
    val sessionId: String,
    val userId: String,
    val roles: List<String>,
    val deviceId: String,
    val createdAt: Instant,
    val absoluteExpiresAt: Instant,
)

sealed interface Rotation {
    data class Rotated(val session: SessionRecord) : Rotation
    /** The same refresh token came back within the grace window (two tabs): new access token, no new refresh token. */
    data class Grace(val session: SessionRecord) : Rotation
    /** A refresh token that was already used came back later: treated as stolen. */
    data class Reused(val sessionId: String) : Rotation
    data object Unknown : Rotation
}

enum class RevokeReason { LOGOUT, REUSE, ADMIN, PASSWORD_CHANGED, WITHDRAWN }

interface SessionStore {
    fun create(session: SessionRecord, refreshHash: String, ttl: Duration)
    fun find(sessionId: String): SessionRecord?
    fun rotate(oldHash: String, newHash: String, now: Instant, refreshTtl: Duration, grace: Duration): Rotation
    fun sessionIdForRefresh(refreshHash: String): String?
    fun revoke(sessionId: String, reason: RevokeReason)
    fun sessionsOf(userId: String): Set<String>
}
