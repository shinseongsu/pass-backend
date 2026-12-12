package com.pass.market.application

import com.pass.contracts.event.BrokerQuotePayload
import com.pass.market.application.port.MarketQuotePublisher
import com.pass.market.application.port.QuoteExtra
import com.pass.market.application.port.QuoteWriter
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.OrderBook
import com.pass.market.domain.PriceStep
import com.pass.market.domain.Quote
import com.pass.market.domain.SymbolKey
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** One `broker.quote` message as the application sees it (Kafka details stay in infrastructure). */
data class IncomingQuote(val eventId: String, val environment: String?, val occurredAt: Instant, val payload: BrokerQuotePayload)

/**
 * `broker.quote` → Redis → SSE → `market.quote` (04 1장, 7.1). Duplicates are dropped by `eventId` (last 100,000).
 * Within one batch only the last value per symbol goes to Redis and SSE; every trade that passed the order check goes to
 * `market.quote` with its source's visibility. A value older than the last accepted one or than Redis by `(tradedAt, volume)`
 * is dropped everywhere (R-2). Redis or Kafka failures are counted, never retried.
 */
class QuoteIngestService(
    private val writer: QuoteWriter,
    private val settings: SourceSettings,
    private val hub: StreamHub,
    private val freshness: FreshnessMonitor,
    private val publisher: MarketQuotePublisher,
    private val clock: Clock,
    private val log: MarketLog,
) {
    private val seen = object : LinkedHashMap<String, Boolean>(1024, 0.75f, false) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > MAX_SEEN
    }
    private val seq = ConcurrentHashMap<String, AtomicLong>()
    private val last = ConcurrentHashMap<String, Pair<Instant, BigDecimal>>()
    val dropped = AtomicLong()

    fun ingest(batch: List<IncomingQuote>) {
        val fresh = synchronized(seen) { batch.filter { seen.put(it.eventId, true) == null } }
        dropped.addAndGet((batch.size - fresh.size).toLong())
        val now = clock.instant()
        val trades = fresh.filter { it.payload.price != null }.mapNotNull { incoming -> quote(incoming, now)?.let { incoming to it } }
            .filter { (_, quote) -> inOrder(quote) }
        // Per symbol: Redis decides first (compare by tradedAt, volume), then only values it kept go to market.quote,
        // in arrival order with a growing seq (아키텍처 점검 R-2). A Redis failure still lets them through (counted).
        trades.groupBy { it.second.key }.forEach { (key, list) ->
            val quote = list.last().second
            val shared = settings.all().firstOrNull { it.id == quote.sourceId }?.shareWithOtherUsers == true
            val written = runCatching { writer.saveIfNewer(quote, shared) }.onFailure { log.storeFailed("write", it) }.getOrDefault(true)
            if (!written) { dropped.addAndGet(list.size.toLong()); return@forEach }
            list.forEach { (incoming, accepted) ->
                val p = incoming.payload
                val number = seq.computeIfAbsent(key.id) { AtomicLong(now.toEpochMilli() * 1000) }.incrementAndGet()
                publisher.publish(accepted, incoming.eventId, number, QuoteExtra(p.tradeVolume, p.tradeAmount, p.change, p.changeRate), shared)
            }
            hub.quote(quote)
            freshness.ticked(quote.key, now, Duration.between(quote.eventAt ?: now, now))
        }
        fresh.filter { it.payload.asks != null || it.payload.bids != null }.mapNotNull { book(it) }.associateBy { it.key }.values.forEach { book ->
            runCatching { writer.saveOrderBook(book) }.onFailure { log.storeFailed("write", it) }
            hub.orderBook(book)
        }
    }

    /** Drops a trade older than the last accepted one for its symbol, by `(tradedAt, volume)` like Redis (04 7.1). */
    private fun inOrder(quote: Quote): Boolean {
        val at = quote.tradedAt ?: return true
        var accepted = false
        last.compute(quote.key.id) { _, old ->
            val newer = old == null || at > old.first || (at == old.first && (quote.volume ?: BigDecimal.ZERO) >= old.second)
            accepted = newer
            if (newer) at to (quote.volume ?: BigDecimal.ZERO) else old
        }
        if (!accepted) dropped.incrementAndGet()
        return accepted
    }

    private fun key(p: BrokerQuotePayload): SymbolKey? = SymbolKey.of(p.market, if (p.market == "OVERSEAS") "${p.exchange}.${p.symbol}" else p.symbol)

    private fun quote(incoming: IncomingQuote, now: Instant): Quote? {
        val p = incoming.payload
        val key = key(p) ?: return null
        val price = p.price ?: return null
        return Quote(key, if (p.market == "OVERSEAS") "USD" else "KRW", price, p.change?.let { price - it }, p.open, p.high, p.low,
            p.accumulatedVolume, p.broker, "${p.broker}_${if (p.delivery == "POLLING") "REST" else "WS"}", now, p.exchangeTime,
            incoming.environment, incoming.occurredAt)
    }

    private fun book(incoming: IncomingQuote): OrderBook? {
        val p = incoming.payload
        val key = key(p) ?: return null
        return OrderBook(key, p.asks.orEmpty().map { PriceStep(it.price, it.quantity) }, p.bids.orEmpty().map { PriceStep(it.price, it.quantity) },
            p.exchangeTime, "${p.broker}_WS", p.broker)
    }

    private companion object {
        const val MAX_SEEN = 100_000
    }
}
