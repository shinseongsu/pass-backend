package com.pass.contracts.internal.broker

import java.time.Instant

/**
 * PUT /internal/v1/broker/subscriptions (06-증권사-연결.md 6-7): the whole wanted list replaces the previous one.
 * The environment follows the market as in 6-6 (DOMESTIC → kr-demo, OVERSEAS → us-demo), so one list covers both.
 * `channel`: QUOTE (체결가) or ORDERBOOK (호가). `exchange` is required for OVERSEAS (NAS, NYS, AMS).
 */
data class BrokerSubscriptionItem(val market: String, val exchange: String?, val symbol: String, val channel: String)

data class BrokerSubscriptionRequest(val subscriber: String, val items: List<BrokerSubscriptionItem>)

/** broker refuses a longer list whole (400); market sends at most this many, most wanted first (security review 3, S-12). */
object BrokerSubscriptionLimits {
    const val MAX_ITEMS = 1000
}

/** `status`: ACTIVE (confirmed), PENDING (sent, not confirmed yet), POLLING (REST, no WebSocket), REJECTED_LIMIT, FAILED. */
data class BrokerSubscriptionResult(
    val market: String,
    val exchange: String?,
    val symbol: String,
    val channel: String,
    val status: String,
    val reason: String?,
)

/** Answer to PUT and GET. `limit`/`used` count WebSocket registrations; `lastFrameAt` includes PINGPONG. */
data class BrokerSubscriptionsResponse(
    val items: List<BrokerSubscriptionResult>,
    val limit: Int,
    val used: Int,
    val connected: Boolean,
    val lastFrameAt: Instant?,
)
