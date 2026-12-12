package com.pass.client.bithumb

/**
 * The only Bithumb calls this project may make (bithumb-docs, `[API 2.0]PUBLIC API`; 06 6-14 허용 경로). All are GETs
 * under `https://api.bithumb.com/v1` without a key. `category` is the documented limit category (docs/api-요청-수-제한-안내
 * 13-41줄): 150 per second per IP, shared by every API of the category.
 * - `GET /v1/ticker` (현재가-조회): `markets` comma separated, at most 200 (since 2026-10-13); answer an array.
 * - `GET /v1/orderbook` (호가-조회): `markets`; one pair gives up to 30 levels. There is no `count` and no `level`.
 */
enum class BithumbEndpoint(val path: String, val operationId: String, val category: String) {
    TICKER("/v1/ticker", "현재가-조회", "ticker"),
    ORDERBOOK("/v1/orderbook", "호가-조회", "orderbook"),
}

enum class BithumbErrorKind {
    /** 429, or this side's own count reached 150 in the current second. */
    RATE_LIMITED,
    UPSTREAM_UNREACHABLE,
    UPSTREAM_HTTP_ERROR,
    INVALID_RESPONSE,

    /** An unknown pair. Bithumb answers it with HTTP 200 and `{"error":{"name":404,"message":"Code not found"}}` (2026-12-11 실제 호출). */
    INVALID_SYMBOL,
}

/** [retryAfterSeconds]: how long this side waits before sending again (Bithumb documents no `Retry-After`). */
class BithumbFailure(val kind: BithumbErrorKind, val status: Int? = null, val retryAfterSeconds: Long? = null) :
    RuntimeException(kind.name, null, false, false)
