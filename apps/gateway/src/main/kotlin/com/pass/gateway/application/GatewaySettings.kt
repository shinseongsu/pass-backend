package com.pass.gateway.application

import com.pass.gateway.domain.MigrationMode
import java.net.URI
import org.springframework.boot.context.properties.ConfigurationProperties

/** `pass.gateway.*` (02-입구-인증-관리.md 5.1, 6.1.5, 6.1.7). */
@ConfigurationProperties("pass.gateway")
data class GatewaySettings(
    /** Screens allowed to send writes (Origin check) and CORS requests. */
    val allowedOrigins: List<String> = emptyList(),
    /** The admin screen. Only these origins may write to /admin/v1. */
    val adminOrigins: List<String> = emptyList(),
    val rateLimit: RateLimit = RateLimit(),
    val migration: Migration = Migration(),
    val sse: Sse = Sse(),
    val paths: Paths = Paths(),
) {
    /**
     * Which paths this entrance serves (사용자 결정 2026-12-14: one gateway program started three times as `user`,
     * `stream` and `admin`, 02 6.1.0). Anything else is 404 before the login check, so the customer entrance never
     * answers for the operator API and the other way round. Spring path patterns; an empty [include] serves every path.
     */
    data class Paths(val include: List<String> = emptyList(), val exclude: List<String> = emptyList())

    /** SSE relay rules (02 6.1.4). The per-user stream count is kept by each SSE server (market StreamHub, 6 per user). */
    data class Sse(
        val paths: List<String> = listOf("/api/v1/market/stream", "/api/v1/accounts/stream"),
        val sessionCheckInterval: java.time.Duration = java.time.Duration.ofSeconds(60),
        val heartbeatTimeout: java.time.Duration = java.time.Duration.ofSeconds(45),
        /** Open streams this entrance relays at once; the next one gets 503 `STREAMS_FULL`. 0 = no limit. */
        val maxOpenStreams: Int = 0,
    )

    data class RateLimit(
        val anonPerMinute: Int = 60,
        val loginPerMinute: Int = 10,
        val refreshPerMinute: Int = 30,
        val readPerMinute: Int = 600,
        val writePerMinute: Int = 60,
        val adminLoginPerMinute: Int = 5,
        val adminPerMinute: Int = 30,
        /** New orders and cancels per user (02 5.1 `order`: 30). */
        val orderPerMinute: Int = 30,
        /** And per second (02 5.1: 5). */
        val orderPerSecond: Int = 5,
    )

    data class Migration(val routes: List<MigrationRoute> = emptyList())

    data class MigrationRoute(val id: String, val legacy: URI, val candidate: URI, val mode: MigrationMode = MigrationMode.LEGACY)
}
