package com.pass.auth.infrastructure.redis

import com.pass.auth.application.port.RevokeReason
import com.pass.auth.application.port.Rotation
import com.pass.auth.application.port.SessionRecord
import com.pass.auth.application.port.SessionStore
import java.time.Duration
import java.time.Instant
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.stereotype.Component

/**
 * Sessions and refresh tokens in Redis (02-입구-인증-관리.md 5.2). Only hashes of tokens are stored.
 * The gateway reads `auth:session:{sid}` and `auth:revoked:{sid}` to accept or refuse a request.
 * Rotation runs as one script so two tabs refreshing at once cannot both win or both lose.
 */
@Component
class RedisSessionStore(private val redis: StringRedisTemplate) : SessionStore {
    override fun create(session: SessionRecord, refreshHash: String, ttl: Duration) {
        val key = sessionKey(session.sessionId)
        redis.opsForHash<String, String>().putAll(key, mapOf(
            "userId" to session.userId, "roles" to session.roles.joinToString(","), "deviceId" to session.deviceId,
            "rtHash" to refreshHash, "createdAt" to session.createdAt.toEpochMilli().toString(),
            "absoluteExpiresAt" to session.absoluteExpiresAt.toEpochMilli().toString(),
        ))
        redis.expire(key, ttl)
        redis.opsForValue().set(refreshKey(refreshHash), session.sessionId, ttl)
        redis.opsForSet().add(userSessionsKey(session.userId), session.sessionId)
        redis.expire(userSessionsKey(session.userId), USER_SET_TTL)
    }

    override fun find(sessionId: String): SessionRecord? {
        val fields = redis.opsForHash<String, String>().entries(sessionKey(sessionId))
        if (fields.isEmpty()) return null
        return SessionRecord(
            sessionId = sessionId,
            userId = fields["userId"] ?: return null,
            roles = fields["roles"].orEmpty().split(',').filter { it.isNotBlank() },
            deviceId = fields["deviceId"].orEmpty(),
            createdAt = Instant.ofEpochMilli(fields["createdAt"]?.toLongOrNull() ?: return null),
            absoluteExpiresAt = Instant.ofEpochMilli(fields["absoluteExpiresAt"]?.toLongOrNull() ?: return null),
        )
    }

    override fun rotate(oldHash: String, newHash: String, now: Instant, refreshTtl: Duration, grace: Duration): Rotation {
        val result = redis.execute(rotateScript, listOf(refreshKey(oldHash), usedKey(oldHash), refreshKey(newHash)),
            now.toEpochMilli().toString(), newHash, refreshTtl.seconds.toString(), grace.toMillis().toString(), SESSION_PREFIX)
        val outcome = result?.getOrNull(0)?.toString()
        val sessionId = result?.getOrNull(1)?.toString().orEmpty()
        return when (outcome) {
            "rotated" -> find(sessionId)?.let { Rotation.Rotated(it) } ?: Rotation.Unknown
            "grace" -> find(sessionId)?.let { Rotation.Grace(it) } ?: Rotation.Unknown
            "reused" -> Rotation.Reused(sessionId)
            else -> Rotation.Unknown
        }
    }

    override fun sessionIdForRefresh(refreshHash: String): String? = redis.opsForValue().get(refreshKey(refreshHash))

    override fun revoke(sessionId: String, reason: RevokeReason) {
        val key = sessionKey(sessionId)
        val fields = redis.opsForHash<String, String>().entries(key)
        fields["rtHash"]?.let { redis.delete(refreshKey(it)) }
        redis.delete(key)
        fields["userId"]?.let { redis.opsForSet().remove(userSessionsKey(it), sessionId) }
        redis.opsForValue().set(REVOKED_PREFIX + sessionId, reason.name, REVOKED_TTL)
    }

    override fun sessionsOf(userId: String): Set<String> = redis.opsForSet().members(userSessionsKey(userId)).orEmpty()

    private companion object {
        const val SESSION_PREFIX = "auth:session:"
        const val REVOKED_PREFIX = "auth:revoked:"
        val USER_SET_TTL: Duration = Duration.ofDays(30)
        val REVOKED_TTL: Duration = Duration.ofHours(1)

        fun sessionKey(sessionId: String) = SESSION_PREFIX + sessionId
        fun refreshKey(hash: String) = "auth:rt:$hash"
        fun usedKey(hash: String) = "auth:rt-used:$hash"
        fun userSessionsKey(userId: String) = "auth:user-sessions:$userId"

        // KEYS: rt:{old}, rt-used:{old}, rt:{new}. ARGV: now ms, new hash, refresh ttl s, grace ms, session key prefix.
        // The session key is derived inside the script, which is fine on the single Redis this design uses.
        val rotateScript: RedisScript<List<*>> = RedisScript.of(
            """
            local sid = redis.call('GET', KEYS[1])
            if sid then
              local skey = ARGV[5] .. sid
              redis.call('DEL', KEYS[1])
              local absolute = tonumber(redis.call('HGET', skey, 'absoluteExpiresAt'))
              if not absolute then return {'unknown', sid} end
              local ttl = math.min(tonumber(ARGV[3]), math.floor((absolute - tonumber(ARGV[1])) / 1000))
              if ttl <= 0 then return {'unknown', sid} end
              redis.call('SET', KEYS[2], sid .. '|' .. ARGV[1], 'EX', ARGV[3])
              redis.call('SET', KEYS[3], sid, 'EX', ttl)
              redis.call('HSET', skey, 'rtHash', ARGV[2])
              redis.call('EXPIRE', skey, ttl)
              return {'rotated', sid}
            end
            local used = redis.call('GET', KEYS[2])
            if used then
              local cut = string.find(used, '|', 1, true)
              local usedSid = string.sub(used, 1, cut - 1)
              local usedAt = tonumber(string.sub(used, cut + 1))
              if tonumber(ARGV[1]) - usedAt <= tonumber(ARGV[4]) then return {'grace', usedSid} end
              return {'reused', usedSid}
            end
            return {'unknown', ''}
            """.trimIndent(),
            List::class.java,
        ) as RedisScript<List<*>>
    }
}
