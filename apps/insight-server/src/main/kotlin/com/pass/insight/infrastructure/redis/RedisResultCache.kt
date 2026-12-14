package com.pass.insight.infrastructure.redis

import com.pass.insight.application.port.ResultCache
import java.time.Duration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.stereotype.Component

/**
 * Redis `insight:ranking:*` (30 s) and `insight:search:*` (5 min), 07 C5. The ACL lets the `insight` user touch `insight:*`
 * only. Redis down = no cache: the answer is computed again (never an error for the user).
 */
@Component
class RedisResultCache(private val redis: StringRedisTemplate) : ResultCache {
    override fun get(key: String): String? = runCatching { redis.opsForValue().get(key) }.getOrNull()

    override fun put(key: String, value: String, seconds: Long) {
        runCatching { redis.opsForValue().set(key, value, Duration.ofSeconds(seconds)) }
    }
}
