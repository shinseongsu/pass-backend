package com.pass.gateway

import com.pass.gateway.application.PublicKeySource
import com.pass.gateway.application.RateLimitCounter
import com.pass.gateway.application.SessionPresence
import com.pass.gateway.application.SessionState
import com.pass.gateway.domain.Requirement
import com.pass.gateway.infrastructure.MemoryRateLimitCounter
import com.pass.support.authtoken.AccessClaims
import com.pass.support.authtoken.AccessTokens
import com.pass.support.authtoken.TokenAudience
import java.security.KeyPairGenerator
import java.util.concurrent.ConcurrentHashMap
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import reactor.core.publisher.Mono

/** Stands in for auth-server's keys and Redis in gateway tests: mint tokens and decide which sessions exist. */
object TestAuth {
    private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    val sessions = ConcurrentHashMap<String, SessionState>()
    @Volatile var redisDown = false

    fun token(userId: String = "user-1", sessionId: String = "sid-1", audience: String = TokenAudience.USER, lifetimeSeconds: Long = 600,
              keyId: String = "test"): String {
        val now = System.currentTimeMillis() / 1000
        if (lifetimeSeconds > 0) sessions.putIfAbsent(sessionId, SessionState.ACTIVE)
        return AccessTokens.sign(AccessClaims(TokenAudience.ISSUER, audience, userId, sessionId, listOf("USER"), now - 5, now + lifetimeSeconds, "jti"),
            keyId, pair.private)
    }

    @TestConfiguration
    class Beans {
        @Bean @Primary
        fun testKeys() = object : PublicKeySource {
            override fun keys() = Mono.just(mapOf("test" to pair.public))
            override fun refreshed() = keys()
        }

        @Bean @Primary
        fun testSessions() = object : SessionPresence {
            override fun state(requirement: Requirement, sessionId: String): Mono<SessionState> =
                if (redisDown) Mono.error(IllegalStateException("redis down")) else Mono.just(sessions[sessionId] ?: SessionState.MISSING)
        }

        @Bean @Primary
        fun testCounter() = object : RateLimitCounter {
            private val memory = MemoryRateLimitCounter()
            override fun incrementAndGet(key: String, ttlSeconds: Long) = Mono.just(memory.incrementAndGet(key, ttlSeconds))
        }
    }
}
