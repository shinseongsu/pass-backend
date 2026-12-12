package com.pass.auth.infrastructure.redis

import com.pass.auth.application.port.Counters
import java.time.Duration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.stereotype.Component

/** Counters with a fixed window: the expiry is set by the first increment only. */
@Component
class RedisCounters(private val redis: StringRedisTemplate) : Counters {
    private val incrementScript = RedisScript.of<Long>(
        """
        local count = redis.call('INCR', KEYS[1])
        if count == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end
        return count
        """.trimIndent(),
        Long::class.java,
    )

    override fun increment(key: String, ttl: Duration): Long =
        redis.execute(incrementScript, listOf(key), ttl.seconds.toString()) ?: 0

    override fun get(key: String): Long = redis.opsForValue().get(key)?.toLongOrNull() ?: 0

    override fun delete(key: String) {
        redis.delete(key)
    }
}
