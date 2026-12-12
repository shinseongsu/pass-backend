package com.pass.contracts.internal

/**
 * Error body of every internal API (RFC 9457 Problem Details + `code`, `traceId`), sent as application/problem+json.
 * `detail` is a fixed, user-safe sentence. Never put exception text, broker messages or secrets in it.
 */
data class InternalProblem(
    val type: String = "about:blank",
    val title: String,
    val status: Int,
    val detail: String? = null,
    val code: String,
    val traceId: String? = null,
    /** Broker response code (8 upper-case letters or digits) when a broker refused the request. */
    val brokerCode: String? = null,
) {
    companion object {
        const val MEDIA_TYPE = "application/problem+json"
    }
}
