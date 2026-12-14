package com.pass.support.internalapi

import java.net.URI
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

/**
 * `pass.internal-api.*` (01-공통-인프라.md 6.2, 6.3).
 * - `secret`: PASS_INTERNAL_API_SECRET. When empty, a local development key file is used (see [InternalSecret]).
 * - `allowed-callers`: which servers may call which guarded paths. First matching rule wins; no match = 403.
 * - `protected-path-prefixes`: paths that require a signed internal call. Behind the gateway, servers add `/api/`
 *   so the screens can reach them only through the gateway.
 * - `targets`: servers this server calls, with their own timeouts.
 */
@ConfigurationProperties("pass.internal-api")
data class InternalApiProperties(
    val secret: String = "",
    val clockSkew: Duration = Duration.ofSeconds(30),
    val allowedCallers: List<CallerRule> = emptyList(),
    val protectedPathPrefixes: List<String> = listOf("/internal/"),
    val targets: Map<String, Target> = emptyMap(),
) {
    data class CallerRule(val pattern: String, val callers: List<String>)

    data class Target(
        val baseUrl: URI,
        val connectTimeout: Duration = Duration.ofMillis(500),
        val readTimeout: Duration = Duration.ofSeconds(3),
        /** Automatic retries for GET only. POST, PUT and DELETE are never retried. */
        val getRetries: Int = 2,
        /**
         * The server this target reaches when the key is a second name for it with other waits (18단계: `market-bars` =
         * market-server with a longer read timeout for past bars). Null = the key is the server name.
         */
        val server: String? = null,
    )
}
