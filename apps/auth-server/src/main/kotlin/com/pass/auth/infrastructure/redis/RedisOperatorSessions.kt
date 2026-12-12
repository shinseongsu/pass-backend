package com.pass.auth.infrastructure.redis

import com.pass.auth.application.port.OperatorSession
import com.pass.auth.application.port.OperatorSessions
import java.time.Duration
import java.time.Instant
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component

/**
 * `auth:op-session:{sid}` (09 16장). The key's expiry is the idle limit; each touch moves it forward but never
 * past the absolute end. The gateway only checks that the key exists (read-only ACL).
 */
@Component
class RedisOperatorSessions(private val redis: StringRedisTemplate) : OperatorSessions {
    override fun create(session: OperatorSession, idle: Duration) {
        val key = PREFIX + session.sessionId
        redis.opsForHash<String, String>().putAll(key, mapOf(
            "operatorId" to session.operatorId,
            "createdAt" to session.createdAt.toEpochMilli().toString(),
            "absoluteExpiresAt" to session.absoluteExpiresAt.toEpochMilli().toString(),
        ))
        redis.expire(key, idle)
    }

    override fun find(sessionId: String): OperatorSession? {
        val fields = redis.opsForHash<String, String>().entries(PREFIX + sessionId)
        return OperatorSession(
            sessionId,
            fields["operatorId"] ?: return null,
            Instant.ofEpochMilli(fields["createdAt"]?.toLongOrNull() ?: return null),
            Instant.ofEpochMilli(fields["absoluteExpiresAt"]?.toLongOrNull() ?: return null),
        )
    }

    override fun touch(sessionId: String, idle: Duration, now: Instant): Boolean {
        val session = find(sessionId) ?: return false
        val left = Duration.between(now, session.absoluteExpiresAt)
        if (left <= Duration.ZERO) return false
        return redis.expire(PREFIX + sessionId, minOf(idle, left)) == true
    }

    override fun revoke(sessionId: String) {
        redis.delete(PREFIX + sessionId)
        redis.opsForValue().set("auth:revoked:$sessionId", "LOGOUT", Duration.ofHours(1))
    }

    private companion object {
        const val PREFIX = "auth:op-session:"
    }
}
