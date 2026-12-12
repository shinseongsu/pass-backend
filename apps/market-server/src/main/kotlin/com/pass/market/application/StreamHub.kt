package com.pass.market.application

import com.pass.core.UuidV7
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Feed
import com.pass.market.domain.Holder
import com.pass.market.domain.OrderBook
import com.pass.market.domain.Quote
import com.pass.market.domain.SourcePlan
import com.pass.market.domain.SymbolKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/** One open SSE response. [send] returns false when the client is gone. Implemented in presentation. */
interface StreamChannel {
    fun send(id: String?, event: String?, data: Map<String, Any?>?, comment: String? = null): Boolean

    /** `retry: <millis>`: how long the browser waits before reconnecting (04 6.5 `retry: 3000`). */
    fun retry(millis: Long): Boolean

    fun close()
}

class StreamNotFound : RuntimeException("STREAM_NOT_FOUND", null, false, false)

/**
 * Dashboard SSE streams (04 6.5). Each stream has an owner, a symbol list and a "latest value per symbol" buffer that is
 * flushed every 250 ms (묶어 보내기). Values from a source the owner may not see never enter the buffer (04 2-1).
 * A stream whose connection dropped is kept [grace] for `Last-Event-ID` resume, then its feeds are released.
 */
class StreamHub(
    private val subscriptions: SubscriptionManager,
    private val store: QuoteStore,
    private val settings: SourceSettings,
    private val quoteView: (Quote) -> Map<String, Any?>,
    private val clock: Clock,
    private val log: MarketLog,
    private val grace: Duration = Duration.ofSeconds(30),
    /** 02 5.1 "SSE 동시 연결 수(사용자당 6개)": open and lost-in-grace streams together (security review 3, S-11). */
    private val maxStreamsPerUser: Int = 6,
) {
    private class Stream(val id: String, val userId: String, val order: Long) {
        @Volatile var channel: StreamChannel? = null
        @Volatile var feeds: Set<Feed> = emptySet()
        @Volatile var lostAt: Instant? = null
        var seq = 0L
        val pending = LinkedHashMap<String, Pair<String, Map<String, Any?>>>()
    }

    private val streams = ConcurrentHashMap<String, Stream>()
    private val opened = AtomicLong()

    /** Opens or resumes (same owner, within the grace) a stream. Sends `retry` and `ready`. */
    fun open(userId: String, lastEventId: String?, channel: StreamChannel): String {
        val resumed = lastEventId?.substringBefore(':')?.let { streams[it] }?.takeIf { it.userId == userId }
        val stream = resumed ?: synchronized(streams) {
            makeRoom(userId)
            Stream(UuidV7.next().toString(), userId, opened.incrementAndGet()).also { streams[it.id] = it }
        }
        synchronized(stream) {
            stream.channel?.close()
            stream.channel = channel
            stream.lostAt = null
            channel.retry(3000)
            emit(stream, "ready", mapOf("streamId" to stream.id, "resync" to (resumed == null), "serverTime" to clock.instant().toString()))
        }
        log.stream(if (resumed == null) "sse.stream.opened" else "sse.stream.resumed", stream.id)
        if (resumed != null) snapshot(stream, stream.feeds.map { it.key }.toSet())
        return stream.id
    }

    /** Replaces the stream's symbols (at most [max]). Returns the mode per feed (04 6.2). */
    fun replace(userId: String, streamId: String, feeds: List<Feed>, max: Int): List<Pair<Feed, String>> {
        val stream = streams[streamId]?.takeIf { it.userId == userId } ?: throw StreamNotFound()
        require(feeds.map { it.key }.distinct().size <= max) { "TOO_MANY_SYMBOLS" }
        val added = feeds.map { it.key }.toSet() - stream.feeds.map { it.key }.toSet()
        stream.feeds = feeds.toSet()
        subscriptions.replace(Holder(Holder.Type.VIEWER, stream.id), feeds)
        snapshot(stream, added)
        return feeds.map { it to subscriptions.mode(it) }
    }

    fun quote(quote: Quote) = offer(Feed(quote.key, com.pass.market.domain.Channel.QUOTE), quote.sourceId, "quote") { quoteView(quote) + ("snapshot" to false) }

    fun orderBook(book: OrderBook) = offer(Feed(book.key, com.pass.market.domain.Channel.ORDERBOOK), book.sourceId, "orderbook") { QuoteViews.of(book) }

    /** `freshness` goes out at once (state changes are rare and matter). */
    fun freshness(key: SymbolKey, state: String) = streams.values.filter { s -> s.feeds.any { it.key == key } }.forEach { stream ->
        synchronized(stream) { emit(stream, "freshness", mapOf("key" to key.id, "market" to key.market.name, "symbol" to key.id.substringAfter(':'), "state" to state)) }
    }

    /** Every 250 ms: the latest value per symbol and event. */
    fun flush() = streams.values.forEach { stream ->
        synchronized(stream) {
            val batch = stream.pending.values.toList()
            stream.pending.clear()
            batch.forEach { (event, data) -> emit(stream, event, data) }
        }
    }

    /** Every 15 s a comment line keeps proxies from closing the connection; also ends streams past their grace. */
    fun ping() {
        val now = clock.instant()
        streams.values.forEach { stream ->
            synchronized(stream) { if (stream.channel?.send(null, null, null, comment = "ping") == false) lost(stream) }
            val lostAt = stream.lostAt
            if (lostAt != null && Duration.between(lostAt, now) >= grace) {
                streams.remove(stream.id)
                subscriptions.replace(Holder(Holder.Type.VIEWER, stream.id), emptyList())
                log.stream("sse.stream.closed", stream.id)
            }
        }
    }

    fun count(): Int = streams.size

    /** Ends the user's lost streams first, then the oldest open ones, until a new one fits. */
    private fun makeRoom(userId: String) {
        val mine = streams.values.filter { it.userId == userId }
        if (mine.size < maxStreamsPerUser) return
        mine.sortedWith(compareBy({ it.channel != null }, { it.order })).take(mine.size - maxStreamsPerUser + 1).forEach { stream ->
            if (streams.remove(stream.id) == null) return@forEach
            synchronized(stream) { stream.channel?.close(); stream.channel = null }
            subscriptions.replace(Holder(Holder.Type.VIEWER, stream.id), emptyList())
            log.stream("sse.stream.evicted", stream.id)
        }
    }

    private fun offer(feed: Feed, sourceId: String, event: String, data: () -> Map<String, Any?>) {
        val targets = streams.values.filter { feed in it.feeds && it.channel != null }
        if (targets.isEmpty()) return
        val body = data()
        targets.filter { visible(it.userId, sourceId) }.forEach { stream ->
            synchronized(stream) { stream.pending["$event:${feed.key.id}"] = event to body }
        }
    }

    private fun snapshot(stream: Stream, keys: Set<SymbolKey>) = keys.forEach { key ->
        val quote = runCatching { store.latest(key) }.getOrNull() ?: return@forEach
        if (!visible(stream.userId, quote.sourceId)) return@forEach
        synchronized(stream) { emit(stream, "quote", quoteView(quote) + ("snapshot" to true)) }
    }

    private fun visible(userId: String, sourceId: String) = SourcePlan.forUser(settings.all(), userId).any { it.id == sourceId }

    private fun emit(stream: Stream, event: String, data: Map<String, Any?>) {
        val channel = stream.channel ?: return
        stream.seq++
        if (!channel.send("${stream.id}:${stream.seq}", event, data)) lost(stream)
    }

    private fun lost(stream: Stream) {
        if (stream.channel == null) return
        stream.channel = null
        stream.lostAt = clock.instant()
        log.stream("sse.stream.lost", stream.id)
    }

    /** Called by presentation when the response completes or times out. */
    fun disconnected(streamId: String, channel: StreamChannel) {
        val stream = streams[streamId] ?: return
        synchronized(stream) { if (stream.channel === channel) lost(stream) }
    }
}
