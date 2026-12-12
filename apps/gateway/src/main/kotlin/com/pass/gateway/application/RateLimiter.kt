package com.pass.gateway.application

import com.pass.gateway.domain.FixedWindow
import com.pass.gateway.domain.RateLimitBucket
import com.pass.gateway.domain.RateLimitDecision
import java.time.Clock
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono

/** Where counts are kept: Redis `gw:rl:*`, falling back to memory while Redis is down (02 10장). */
interface RateLimitCounter {
    fun incrementAndGet(key: String, ttlSeconds: Long): Mono<Long>
}

@Service
class RateLimiter(private val counter: RateLimitCounter, private val settings: GatewaySettings, private val clock: Clock = Clock.systemUTC()) {
    fun check(bucket: RateLimitBucket, subject: String): Mono<RateLimitDecision> {
        val now = clock.instant().epochSecond
        val limit = when (bucket) {
            RateLimitBucket.ANON -> settings.rateLimit.anonPerMinute
            RateLimitBucket.LOGIN -> settings.rateLimit.loginPerMinute
            RateLimitBucket.REFRESH -> settings.rateLimit.refreshPerMinute
            RateLimitBucket.READ -> settings.rateLimit.readPerMinute
            RateLimitBucket.WRITE -> settings.rateLimit.writePerMinute
            RateLimitBucket.ADMIN_LOGIN -> settings.rateLimit.adminLoginPerMinute
            RateLimitBucket.ADMIN -> settings.rateLimit.adminPerMinute
            RateLimitBucket.ORDER -> settings.rateLimit.orderPerMinute
        }
        // gw:rl:{bucket}:{subject}:{window start} (02 5.1).
        val key = "gw:rl:${bucket.name.lowercase().replace('_', '-')}:$subject:${FixedWindow.start(now)}"
        return counter.incrementAndGet(key, FixedWindow.SECONDS * 2).map { RateLimitDecision(it <= limit, FixedWindow.retryAfter(now)) }
    }

    /**
     * Orders per user per second (02 5.1 `order`: 5), on top of the per-minute bucket. Key `gw:rl:order-sec:{userId}:{second}`,
     * expiry 5 s. A double click never hits it; a script sending a burst does.
     */
    fun checkOrderSecond(userId: String): Mono<RateLimitDecision> {
        val now = clock.instant().epochSecond
        return counter.incrementAndGet("gw:rl:order-sec:$userId:$now", ORDER_SECOND_TTL)
            .map { RateLimitDecision(it <= settings.rateLimit.orderPerSecond, 1) }
    }

    private companion object {
        const val ORDER_SECOND_TTL = 5L
    }
}
