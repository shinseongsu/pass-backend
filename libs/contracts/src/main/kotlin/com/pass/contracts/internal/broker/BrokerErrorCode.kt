package com.pass.contracts.internal.broker

/** `InternalProblem.code` values returned by every broker server for account and quote queries, with their HTTP status. */
enum class BrokerErrorCode(val status: Int) {
    INVALID_ENVIRONMENT(400),
    INVALID_SYMBOL(400),
    ACCOUNT_NOT_FOUND(404),
    CONFIGURATION_REQUIRED(503),
    CONFIGURATION_INVALID(503),
    AUTHENTICATION_FAILED(502),
    BROKER_REJECTED(502),
    INVALID_RESPONSE(502),
    PAGINATION_FAILED(502),
    PAGINATION_LIMIT(502),
    UPSTREAM_UNREACHABLE(502),
    UPSTREAM_HTTP_ERROR(502),
    RATE_LIMITED(429),
    INTERNAL_ERROR(500),
    ;

    companion object {
        fun fromCode(code: String?): BrokerErrorCode? = entries.find { it.name == code }
    }
}
