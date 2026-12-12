package com.pass.support.internalapi

import com.pass.contracts.internal.InternalProblem

/** Calls another server's `/internal/...` API with signed headers and the current trace. */
interface InternalClient {
    val target: String

    fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T

    /** Never retried automatically. Whether to send again is the caller's business decision. */
    fun <T : Any> post(path: String, body: Any, type: Class<T>): T

    /**
     * Whole-state replacement (e.g. `PUT /internal/v1/broker/subscriptions`). Safe to send again, but like POST it is not
     * retried here; the caller re-sends on its own schedule. Default: unsupported (test doubles that never PUT).
     */
    fun <T : Any> put(path: String, body: Any, type: Class<T>): T = throw UnsupportedOperationException("PUT is not supported by $target")
}

inline fun <reified T : Any> InternalClient.get(path: String, query: Map<String, String?> = emptyMap()): T = get(path, query, T::class.java)

inline fun <reified T : Any> InternalClient.post(path: String, body: Any): T = post(path, body, T::class.java)

inline fun <reified T : Any> InternalClient.put(path: String, body: Any): T = put(path, body, T::class.java)

/**
 * How an internal call failed (01-공통-인프라.md 6.3; same names as the order documents):
 * - NOT_SENT: connection refused or connect timeout. The other server never received it.
 * - UNKNOWN: sent, but no complete answer (read timeout, cut connection, unreadable body).
 * - REJECTED: 4xx answer. RATE_LIMITED: 429. FAILED: 5xx answer from the server.
 */
enum class InternalFailureKind { NOT_SENT, UNKNOWN, REJECTED, RATE_LIMITED, FAILED }

class InternalCallFailure(
    val kind: InternalFailureKind,
    val target: String,
    val status: Int? = null,
    val problem: InternalProblem? = null,
) : RuntimeException("internal call to $target failed: $kind${status?.let { " ($it)" } ?: ""}")
