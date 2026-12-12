package com.pass.gateway.infrastructure

import com.pass.gateway.application.RateLimitCounter
import com.pass.gateway.application.SessionPresence
import com.pass.gateway.application.SessionState
import com.pass.gateway.domain.Requirement
import com.pass.support.logging.field
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import org.slf4j.LoggerFactory
import org.springframework.data.redis.core.ReactiveStringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.stereotype.Component
import reactor.core.publisher.Mono

/** Rate-limit windows in Redis; while Redis is down the counts continue in memory (02 5.1, 10장). */
@Component
class RedisRateLimitCounter(private val redis: ReactiveStringRedisTemplate) : RateLimitCounter {
    private val memory = MemoryRateLimitCounter()
    private val lastWarning = AtomicLong()
    private val script = RedisScript.of<Long>(
        "local c = redis.call('INCR', KEYS[1]) if c == 1 then redis.call('EXPIRE', KEYS[1], ARGV[1]) end return c", Long::class.java)

    override fun incrementAndGet(key: String, ttlSeconds: Long): Mono<Long> =
        redis.execute(script, listOf(key), listOf(ttlSeconds.toString())).next()
            .timeout(TIMEOUT)
            .onErrorResume { failure ->
                warn(failure)
                Mono.fromCallable { memory.incrementAndGet(key, ttlSeconds) }
            }

    // One line per minute at most, so an outage does not flood the log.
    private fun warn(failure: Throwable) {
        val now = System.currentTimeMillis()
        val last = lastWarning.get()
        if (now - last > 60_000 && lastWarning.compareAndSet(last, now)) {
            LoggerFactory.getLogger("gateway.ratelimit").atWarn().field("event", "gateway.ratelimit.fallback").field("result", "memory")
                .field("errorClass", failure.javaClass.simpleName).log("gateway.ratelimit.fallback")
        }
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofMillis(500)
    }
}

/** Reads auth-server's session keys (read-only ACL on `auth:session:*`, `auth:op-session:*`, `auth:revoked:*`). */
@Component
class RedisSessionPresence(private val redis: ReactiveStringRedisTemplate) : SessionPresence {
    override fun state(requirement: Requirement, sessionId: String): Mono<SessionState> {
        val prefix = if (requirement == Requirement.OPERATOR) "auth:op-session:" else "auth:session:"
        return redis.hasKey(prefix + sessionId).flatMap { active ->
            if (active) Mono.just(SessionState.ACTIVE)
            else redis.hasKey("auth:revoked:$sessionId").map { if (it) SessionState.REVOKED else SessionState.MISSING }
        }.timeout(TIMEOUT)
    }

    private companion object {
        val TIMEOUT: Duration = Duration.ofMillis(500)
    }
}
