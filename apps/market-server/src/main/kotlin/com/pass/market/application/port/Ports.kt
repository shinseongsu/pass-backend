package com.pass.market.application.port

import com.pass.market.domain.OrderBook
import com.pass.market.domain.Quote
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey

/** One quote source (04-시세.md 2-1). Each source has its own adapter in infrastructure. */
interface QuoteFeed {
    /** The `pass.market.sources` name this adapter serves (`KIS`, `TOSS`). */
    val sourceId: String

    /** Throws [QuoteFeedFailure] when this source cannot answer; the caller then asks the next source. */
    fun fetch(key: SymbolKey): Quote
}

enum class FeedFailureKind {
    /** The source does not know this symbol (or this market). */
    NOT_FOUND,

    /** The source is down, slow, rate limited or answered something unreadable. */
    UNAVAILABLE,
}

/** Order book of one source (04 6.2 `orderbooks`). Only the crypto sources have one over REST for now (06 6-14). */
interface OrderBookFeed {
    val sourceId: String

    /** Throws [QuoteFeedFailure] like [QuoteFeed.fetch]. */
    fun orderBook(key: SymbolKey): OrderBook
}

class QuoteFeedFailure(val kind: FeedFailureKind, val sourceId: String, val reason: String) : RuntimeException("$sourceId: $kind $reason")

/** Latest quote per symbol (Redis `market:quote:{market}:{symbol}`, 04 5장). Losing it only costs a refetch. */
interface QuoteStore {
    fun latest(key: SymbolKey): Quote?

    /** Writes the REST answer as the newest value. [shared]: its source may be shown to other users (`visibility`). */
    fun save(quote: Quote, shared: Boolean)
}

/** Source settings as configured (`pass.market.sources`). */
fun interface SourceSettings {
    fun all(): List<SourceSetting>
}

/** Saves with the visibility of the quote's source (04 2-1, 5.1 `visibility`). */
interface QuoteWriter {
    /** Writes only when not older than the stored value by `(tradedAt, volume)` (04 7.1). True when written. */
    fun saveIfNewer(quote: com.pass.market.domain.Quote, shared: Boolean): Boolean

    /** Sets `verifiedAt` (and `state=LIVE`) on an existing key; nothing when the key is gone. */
    fun verified(key: SymbolKey, at: java.time.Instant)

    /** Sets `state` on an existing key (STALE, CLOSED). */
    fun state(key: SymbolKey, state: String)

    fun saveOrderBook(book: com.pass.market.domain.OrderBook)
}

/** broker-kis `PUT/GET /internal/v1/broker/subscriptions` (06 6-7). */
interface BrokerSubscriptions {
    fun replace(feeds: List<com.pass.market.domain.Feed>): BrokerFeedStatus

    fun status(): BrokerFeedStatus
}

/** Per feed: ACTIVE, PENDING, POLLING, REJECTED_LIMIT, FAILED (06 6-7) and the broker's connection state. */
data class BrokerFeedStatus(
    val items: Map<com.pass.market.domain.Feed, String>,
    val connected: Boolean,
    val lastFrameAt: java.time.Instant?,
    val limit: Int,
    val used: Int,
)

/** `market.quote` (04 7.2). Fire and forget. */
fun interface MarketQuotePublisher {
    /** [shared]: the source may be shown to other users (04 2-1); receivers show `OWNER_ONLY` values to the key owners only. */
    fun publish(quote: com.pass.market.domain.Quote, sourceEventId: String, seq: Long, extra: QuoteExtra, shared: Boolean)
}

/** Fields of `market.quote` that the screen quote does not keep. */
data class QuoteExtra(val tradeVolume: java.math.BigDecimal?, val tradeAmount: java.math.BigDecimal?, val change: java.math.BigDecimal?,
                      val changeRate: java.math.BigDecimal?)

/** Whether the market is in a session now (instrument `GET /internal/v1/calendar/now`). Null when unknown. */
fun interface MarketHours {
    fun open(market: QuoteMarket): Boolean?
}
