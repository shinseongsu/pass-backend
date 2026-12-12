package com.pass.contracts.redis

/**
 * Redis `market:quote:{market}:{symbol}` (04-시세.md 5장, 5.1). market-server writes it; risk and account read it directly,
 * so the key and field names live here and both sides test against them (04 12장 계약).
 */
object MarketQuoteKeys {
    fun key(market: String, symbol: String) = "market:quote:$market:$symbol"
}

/** Field names of the `market:quote:*` hash. Values are strings; times are ISO-8601 UTC. */
object MarketQuoteFields {
    const val PRICE = "price"
    const val CURRENCY = "currency"
    const val PREV_CLOSE = "prevClose"
    const val CHANGE = "change"
    const val CHANGE_RATE = "changeRate"
    const val OPEN = "open"
    const val HIGH = "high"
    const val LOW = "low"
    const val VOLUME = "volume"
    const val TRADED_AT = "tradedAt"
    const val EVENT_AT = "eventAt"
    const val RECEIVED_AT = "receivedAt"
    const val VERIFIED_AT = "verifiedAt"
    const val STATE = "state"
    const val SOURCE = "source"
    const val SOURCE_ID = "sourceId"
    const val VISIBILITY = "visibility"
    const val SESSION = "session"
    const val ENVIRONMENT = "environment"
    const val VERSION = "version"

    val ALL = listOf(PRICE, CURRENCY, PREV_CLOSE, CHANGE, CHANGE_RATE, OPEN, HIGH, LOW, VOLUME, TRADED_AT, EVENT_AT, RECEIVED_AT,
        VERIFIED_AT, STATE, SOURCE, SOURCE_ID, VISIBILITY, SESSION, ENVIRONMENT, VERSION)
}

/**
 * Who may see a stored quote (04 2-1, 아키텍처 점검 N-1). `OWNER_ONLY`: the source may not be shown to other users
 * (KIS until redistribution is confirmed, Toss); account must not put it on another user's screen. risk uses both for
 * price checks, which are not shown to anyone.
 */
enum class QuoteVisibility { SHARED, OWNER_ONLY }

/** `state` values (04 5.1). risk accepts LIVE only. */
enum class QuoteState { LIVE, DELAYED, STALE, CLOSED }
