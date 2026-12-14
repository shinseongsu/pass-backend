package com.pass.client.upbit

/**
 * The only Upbit calls this project may make (upbit-docs, `public` QUOTATION group; 06 6-14 허용 경로). All are GETs
 * without a key. `rateGroup` is the documented Rate Limit group (reference/rate-limits 128-136줄): 10 per second per IP,
 * shared by every API of the group.
 * - `GET /v1/ticker` (list-tickers): `markets` comma separated; answer `Ticker[]`.
 * - `GET /v1/orderbook` (list-orderbooks): `markets`, `count` (default 30); answer `Orderbook[]` with `orderbook_units`.
 * - `GET /v1/market/all` (list-trading-pairs, group `market`): `is_details=true` adds `market_event` (유의·주의, 19-d C-9).
 * - `GET /v1/candles/days`, `GET /v1/candles/minutes/1` (list-candles-days·list-candles-minutes, group `candle`): `market`, `to`, `count`.
 */
enum class UpbitEndpoint(val path: String, val operationId: String, val rateGroup: String) {
    TICKER("/v1/ticker", "list-tickers", "ticker"),
    ORDERBOOK("/v1/orderbook", "list-orderbooks", "orderbook"),
    MARKET_ALL("/v1/market/all", "list-trading-pairs", "market"),
    // 18단계 백테스트 (07 A15-1): day and one-minute candles, group `candle`, `to` + `count` (최대 200), newest first.
    CANDLES_DAYS("/v1/candles/days", "list-candles-days", "candle"),
    CANDLES_MINUTES_1("/v1/candles/minutes/1", "list-candles-minutes", "candle"),
}

enum class UpbitErrorKind {
    /** 429 (reference/rest-api-guide 162줄) or this side's own count reached 10 in the current second. */
    RATE_LIMITED,

    /** 418: repeated excess, Upbit stopped answering this IP (rest-api-guide 152줄). Nothing goes out for a growing pause. */
    BLOCKED,
    UPSTREAM_UNREACHABLE,
    UPSTREAM_HTTP_ERROR,
    INVALID_RESPONSE,

    /** 404 `Code not found`, or the pair is missing from the answer. */
    INVALID_SYMBOL,
}

/** [retryAfterSeconds]: how long this side waits before sending again (Upbit itself gives no `Retry-After`). */
class UpbitFailure(val kind: UpbitErrorKind, val status: Int? = null, val retryAfterSeconds: Long? = null) :
    RuntimeException(kind.name, null, false, false)
