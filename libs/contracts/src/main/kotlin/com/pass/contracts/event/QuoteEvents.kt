package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant

/** Quote and broker-health topics (01-공통-인프라.md 7.2). Sent directly, not through an outbox; losing one is fine. */
object QuoteTopics {
    /** broker-* → market. Key `<market>:<symbol>` (06-증권사-연결.md 7-1). */
    const val BROKER_QUOTE = "broker.quote"

    /** market → account, strategy, notification, data platform. Key `<market>:<symbol>` (04-시세.md 7.2). */
    const val MARKET_QUOTE = "market.quote"

    /** Compacted, key `<broker>:<environment>:<component>` (06 7-4). */
    const val BROKER_HEALTH = "broker.health"

    fun key(market: String, symbol: String) = "$market:$symbol"
}

object QuoteEventTypes {
    const val BROKER_TRADE = "broker.quote.trade"
    const val BROKER_ORDERBOOK = "broker.quote.orderbook"
    const val BROKER_HEALTH_CHANGED = "broker.health.changed"
    const val MARKET_QUOTE_UPDATED = "market.quote.updated"
}

data class PriceLevel(
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
)

/**
 * `broker.quote` payload (06-증권사-연결.md 7-1). Trades fill the price fields; order books fill [asks]/[bids].
 * `delivery`: STREAM (WebSocket) or POLLING (REST, us-demo). `dataSource`: PAPER (LIVE_READ is off, 6-12).
 * `change`/`changeRate` are signed. [sequence] grows per connection, so order across reconnects uses [exchangeTime].
 * [open], [high], [low], [tradeAmount] were added in stage 7 (optional, same schema version).
 */
data class BrokerQuotePayload(
    val broker: String,
    val market: String,
    val exchange: String,
    val symbol: String,
    val delivery: String,
    val dataSource: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val change: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val changeRate: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val tradeVolume: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val accumulatedVolume: BigDecimal?,
    val asks: List<PriceLevel>?,
    val bids: List<PriceLevel>?,
    val exchangeTime: Instant,
    val receivedAt: Instant,
    val delayed: Boolean,
    val sequence: Long,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val open: BigDecimal? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val high: BigDecimal? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val low: BigDecimal? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val tradeAmount: BigDecimal? = null,
)

/** `broker.health` payload (06 7-4). Sent on change and once a minute. Never holds token values. */
data class BrokerHealthPayload(
    val broker: String,
    val environment: String,
    /** REST_ORDER, REST_QUERY, WS_QUOTE, WS_EXECUTION, TOKEN. */
    val component: String,
    /** UP, DEGRADED, DOWN. */
    val status: String,
    val circuitState: String?,
    val failuresLastMinute: Int,
    val reason: String?,
    val since: Instant,
    val tokenExpiresAt: Instant?,
    /** KIS or FAKE (paper address pointed at broker-fake-server). */
    val upstream: String,
)

/** `market.quote` payload (04-시세.md 7.2). `seq` is a per-symbol counter as a string. */
data class MarketQuotePayload(
    val market: String,
    val symbol: String,
    val exchange: String,
    val currency: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val change: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val changeRate: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val open: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val high: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val low: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val tradeVolume: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val volume: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val tradeAmount: BigDecimal?,
    val tradedAt: Instant,
    val session: String?,
    val source: String,
    val broker: String,
    val state: String,
    val feedNote: String?,
    val seq: String,
    val sourceEventId: String,
    val brokerEventAt: Instant,
    /**
     * `SHARED` or `OWNER_ONLY` (04 2-1, 7.2; 아키텍처 점검 R-1). Added in stage 7 round 3, optional, same schema version.
     * Receivers show `OWNER_ONLY` values only to the source's key owners; a missing value counts as `OWNER_ONLY`.
     */
    val visibility: String? = null,
    /** Source setting name (`KIS`, `TOSS`) the visibility belongs to. */
    val sourceId: String? = null,
)
