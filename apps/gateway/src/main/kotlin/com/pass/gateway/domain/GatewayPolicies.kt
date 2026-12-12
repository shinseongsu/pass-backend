package com.pass.gateway.domain

/**
 * Rate-limit buckets (02-입구-인증-관리.md 5.1, 09 16장). ANON, LOGIN, ADMIN_LOGIN and REFRESH count per client IP;
 * READ, WRITE and ADMIN (operator writes) count per logged-in user or operator.
 */
enum class RateLimitBucket { ANON, LOGIN, ADMIN_LOGIN, REFRESH, READ, WRITE, ADMIN, ORDER }

/** Who may call a path: nobody needs to log in, a customer must, or an operator must (09-회원-가상계좌.md 16장). */
enum class Requirement { NONE, CUSTOMER, OPERATOR }

/**
 * Which paths need which login (02 6.1.1, 09 16장). Everything under /api needs a customer login except the
 * few auth calls that create or end one; everything under /admin/v1 needs an operator login except its own login.
 * Other paths need nothing here because no route serves them (404).
 */
object AccessPolicy {
    private val publicCalls = setOf(
        "GET /api/v1/auth/terms",
        "POST /api/v1/auth/signup", "POST /api/v1/auth/email/verify", "POST /api/v1/auth/email/verify-request",
        "POST /api/v1/auth/login", "POST /api/v1/auth/refresh", "POST /api/v1/auth/logout",
        "POST /api/v1/auth/password/reset-request", "POST /api/v1/auth/password/reset",
        "POST /admin/v1/auth/login", "POST /admin/v1/auth/refresh", "POST /admin/v1/auth/logout",
        "GET /api/v1/auth/oauth/providers", "GET /api/v1/auth/oauth/pending", "POST /api/v1/auth/oauth/complete",
    )
    /** Social login round trip (09 6.1): start, and the provider sending the browser back (Apple with a POST). */
    private val socialCalls = Regex("^(GET /api/v1/auth/oauth/[a-z]+/authorize|(GET|POST) /api/v1/auth/oauth/[a-z]+/callback)$")

    /**
     * Writes that may come from another site: only Apple's form POST back to its callback.
     * It is protected by the one-time `state` instead of the Origin header (and carries no login cookie).
     */
    fun crossSiteWriteAllowed(method: String, path: String): Boolean =
        method.equals("POST", ignoreCase = true) && path == "/api/v1/auth/oauth/apple/callback"

    fun requirement(method: String, path: String): Requirement = when {
        // CORS preflights carry no cookies; the real request that follows is checked.
        method.equals("OPTIONS", ignoreCase = true) -> Requirement.NONE
        "${method.uppercase()} $path" in publicCalls -> Requirement.NONE
        socialCalls.matches("${method.uppercase()} $path") -> Requirement.NONE
        path == "/api" || path.startsWith("/api/") -> Requirement.CUSTOMER
        path == "/admin/v1" || path.startsWith("/admin/v1/") -> Requirement.OPERATOR
        else -> Requirement.NONE
    }
}

data class RateLimitDecision(val allowed: Boolean, val retryAfterSeconds: Long)

/** Which upstream answers a migration route (02 6.1.5). LEGACY is the safe default. */
enum class MigrationMode { LEGACY, CANDIDATE }

/**
 * Headers only servers may set. Copies arriving from outside are removed before anything reads them,
 * so a browser cannot forge a trace, an internal caller, a user or a client IP (02 6.1.2).
 */
object InboundHeaderPolicy {
    private val exact = setOf("traceparent", "tracestate", "baggage", "b3", "x-trace-id", "x-request-id", "x-session-id")
    private val prefixes = listOf("x-pass-", "x-internal-", "x-user-", "x-client-ip", "x-b3-")

    fun isServerOnly(name: String): Boolean {
        val lower = name.lowercase()
        return lower in exact || prefixes.any { lower.startsWith(it) }
    }
}

/** Fixed one-minute windows: the counter key changes every minute. */
object FixedWindow {
    const val SECONDS = 60L

    fun start(epochSecond: Long): Long = epochSecond - Math.floorMod(epochSecond, SECONDS)

    fun retryAfter(epochSecond: Long): Long = start(epochSecond) + SECONDS - epochSecond
}
