package com.pass.gateway

import com.pass.gateway.application.GatewaySettings
import com.pass.gateway.application.RateLimitCounter
import com.pass.gateway.application.RateLimiter
import com.pass.gateway.application.RouteModeService
import com.pass.gateway.domain.AccessPolicy
import com.pass.gateway.domain.FixedWindow
import com.pass.gateway.domain.InboundHeaderPolicy
import com.pass.gateway.domain.MigrationMode
import com.pass.gateway.domain.RateLimitBucket
import com.pass.gateway.domain.Requirement
import com.pass.gateway.infrastructure.MemoryRateLimitCounter
import java.net.URI
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import reactor.core.publisher.Mono

class GatewayRulesTests {
    @Test
    fun `server-only headers are recognised in any letter case, ordinary ones are kept`() {
        for (name in listOf("traceparent", "X-Trace-Id", "x-pass-user-id", "X-PASS-SIGNATURE", "X-User-Roles", "X-Internal-Auth", "X-Client-Ip-Masked", "X-Request-Id")) {
            assertTrue(InboundHeaderPolicy.isServerOnly(name), name)
        }
        for (name in listOf("Cookie", "Content-Type", "Origin", "X-Forwarded-For", "X-Step-Up-Token")) assertFalse(InboundHeaderPolicy.isServerOnly(name), name)
    }

    @Test
    fun `fixed one-minute windows and retry-after`() {
        assertEquals(120, FixedWindow.start(179))
        assertEquals(1, FixedWindow.retryAfter(179))
        assertEquals(60, FixedWindow.retryAfter(180))
    }

    @Test
    fun `limits count per bucket and subject and reset in the next minute`() {
        var now = Instant.parse("2026-12-08T00:00:10Z")
        val clock = object : Clock() {
            override fun instant() = now
            override fun getZone() = ZoneOffset.UTC
            override fun withZone(zone: java.time.ZoneId?) = this
        }
        val memory = MemoryRateLimitCounter { now.toEpochMilli() }
        val counter = object : RateLimitCounter {
            override fun incrementAndGet(key: String, ttlSeconds: Long) = Mono.just(memory.incrementAndGet(key, ttlSeconds))
        }
        val limiter = RateLimiter(counter, GatewaySettings(rateLimit = GatewaySettings.RateLimit(2, 1)), clock)
        fun RateLimiter.decide(bucket: RateLimitBucket, subject: String) = check(bucket, subject).block()!!
        assertTrue(limiter.decide(RateLimitBucket.ANON, "1.1.1.1").allowed)
        assertTrue(limiter.decide(RateLimitBucket.ANON, "1.1.1.1").allowed)
        val third = limiter.decide(RateLimitBucket.ANON, "1.1.1.1")
        assertFalse(third.allowed)
        assertEquals(50, third.retryAfterSeconds)
        assertTrue(limiter.decide(RateLimitBucket.ANON, "2.2.2.2").allowed)
        assertTrue(limiter.decide(RateLimitBucket.LOGIN, "1.1.1.1").allowed)
        assertFalse(limiter.decide(RateLimitBucket.LOGIN, "1.1.1.1").allowed)
        now = now.plusSeconds(60)
        assertTrue(limiter.decide(RateLimitBucket.ANON, "1.1.1.1").allowed)
        // Orders: at most 5 per user per second (02 5.1), counted again in the next second.
        repeat(5) { assertTrue(limiter.checkOrderSecond("u1").block()!!.allowed) }
        val sixth = limiter.checkOrderSecond("u1").block()!!
        assertFalse(sixth.allowed)
        assertEquals(1, sixth.retryAfterSeconds)
        assertTrue(limiter.checkOrderSecond("u2").block()!!.allowed)
        now = now.plusSeconds(1)
        assertTrue(limiter.checkOrderSecond("u1").block()!!.allowed)
    }

    @Test
    fun `migration routes start in their configured mode and can switch back`() {
        val route = GatewaySettings.MigrationRoute("account-balance", URI("http://127.0.0.1:8082"), URI("http://127.0.0.1:8182"))
        val modes = RouteModeService(GatewaySettings(migration = GatewaySettings.Migration(listOf(route))))
        assertEquals(URI("http://127.0.0.1:8082"), modes.target("account-balance"))
        modes.switch("account-balance", MigrationMode.CANDIDATE)
        assertEquals(URI("http://127.0.0.1:8182"), modes.target("account-balance"))
        modes.switch("account-balance", MigrationMode.LEGACY)
        assertEquals(URI("http://127.0.0.1:8082"), modes.target("account-balance"))
        assertNull(modes.target("other"))
    }

    @Test
    fun `which paths need which login`() {
        assertEquals(Requirement.NONE, AccessPolicy.requirement("POST", "/api/v1/auth/login"))
        assertEquals(Requirement.NONE, AccessPolicy.requirement("GET", "/api/v1/auth/terms"))
        assertEquals(Requirement.CUSTOMER, AccessPolicy.requirement("GET", "/api/v1/auth/session"))
        assertEquals(Requirement.CUSTOMER, AccessPolicy.requirement("GET", "/api/v1/auth/login"))
        assertEquals(Requirement.CUSTOMER, AccessPolicy.requirement("GET", "/api/account"))
        assertEquals(Requirement.CUSTOMER, AccessPolicy.requirement("POST", "/api/v1/auth/logout-all"))
        assertEquals(Requirement.NONE, AccessPolicy.requirement("POST", "/admin/v1/auth/login"))
        assertEquals(Requirement.OPERATOR, AccessPolicy.requirement("GET", "/admin/v1/auth/me"))
        assertEquals(Requirement.NONE, AccessPolicy.requirement("POST", "/admin/v1/auth/refresh"))
        assertEquals(Requirement.NONE, AccessPolicy.requirement("OPTIONS", "/api/account"))
        assertEquals(Requirement.NONE, AccessPolicy.requirement("GET", "/apiary"))
        assertEquals(Requirement.NONE, AccessPolicy.requirement("GET", "/api/v1/auth/oauth/kakao/authorize"))
        assertEquals(Requirement.NONE, AccessPolicy.requirement("POST", "/api/v1/auth/oauth/apple/callback"))
        assertEquals(Requirement.CUSTOMER, AccessPolicy.requirement("GET", "/api/v1/auth/oauth/kakao/link"))
        assertEquals(Requirement.CUSTOMER, AccessPolicy.requirement("GET", "/api/v1/auth/oauth/kakao/callback/x"))
        assertEquals(Requirement.CUSTOMER, AccessPolicy.requirement("DELETE", "/api/v1/me"))
        assertTrue(AccessPolicy.crossSiteWriteAllowed("POST", "/api/v1/auth/oauth/apple/callback"))
        assertFalse(AccessPolicy.crossSiteWriteAllowed("POST", "/api/v1/auth/oauth/kakao/callback"))
        assertFalse(AccessPolicy.crossSiteWriteAllowed("POST", "/api/v1/auth/login"))
    }
}
