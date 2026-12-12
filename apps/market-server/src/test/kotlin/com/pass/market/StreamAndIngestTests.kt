package com.pass.market

import com.pass.contracts.event.BrokerQuotePayload
import com.pass.market.application.FreshnessMonitor
import com.pass.market.application.IncomingQuote
import com.pass.market.application.MarketLog
import com.pass.market.application.QuoteIngestService
import com.pass.market.application.QuoteViews
import com.pass.market.application.StreamHub
import com.pass.market.application.StreamNotFound
import com.pass.market.application.port.MarketQuotePublisher
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.assertThrows

class StreamAndIngestTests {
    private val clock = MutableClock(Instant.parse("2026-12-09T01:00:00Z"))
    private val broker = FakeBroker().apply { lastFrameAt = clock.now }
    private val manager = manager(broker, clock)
    private val store = MemoryStore()
    private var share = false
    private val settings = SourceSettings { listOf(SourceSetting("KIS", 1, true, share, setOf("owner"), "KIS")) }
    private val hub = StreamHub(manager, store, settings, { QuoteViews.of(it) }, clock, MarketLog())
    private val freshness = FreshnessMonitor(manager, store, { true }, hub, clock, MarketLog())
    private val published = mutableListOf<Pair<String, Long>>()
    private val publishedPrices = mutableListOf<String>()
    private val publishedShared = mutableListOf<Boolean>()
    private val ingest = QuoteIngestService(store, settings, hub, freshness, MarketQuotePublisher { q, _, seq, _, shared ->
        published += q.key.id to seq; publishedPrices += q.price.toPlainString(); publishedShared += shared
    }, clock, MarketLog())
    private val samsung = SymbolKey.of("DOMESTIC", "005930")!!

    private fun tick(id: String, price: String, second: Long) = IncomingQuote(id, "kr-demo", clock.now, BrokerQuotePayload("KIS", "DOMESTIC", "KRX",
        "005930", "STREAM", "PAPER", BigDecimal(price), BigDecimal("100"), BigDecimal("0.14"), BigDecimal.ONE, BigDecimal(second),
        null, null, Instant.parse("2026-12-09T00:00:00Z").plusSeconds(second), clock.now, false, second))

    @Test
    fun `only the owner of a key-owner-only source gets its ticks, the latest per 250 ms`() {
        val owner = RecordingChannel()
        val other = RecordingChannel()
        val ownerStream = hub.open("owner", null, owner)
        val otherStream = hub.open("someone", null, other)
        hub.replace("owner", ownerStream, listOf(Feed(samsung, Channel.QUOTE)), 100)
        hub.replace("someone", otherStream, listOf(Feed(samsung, Channel.QUOTE)), 100)
        ingest.ingest(listOf(tick("e1", "71000", 1)))
        ingest.ingest(listOf(tick("e2", "71100", 2), tick("e3", "71200", 3), tick("e3", "71200", 3)))
        hub.flush()
        assertEquals(listOf("71200"), owner.named("quote").map { it.third!!["price"] })
        assertEquals(emptyList(), other.named("quote"))
        assertEquals(false, store.shared[samsung], "stored as OWNER_ONLY")
        assertEquals(3, published.size, "every new trade goes to market.quote, the duplicate e3 does not")
        assertEquals(listOf(false, false, false), publishedShared, "market.quote carries OWNER_ONLY for this source (R-1)")
        assertTrue(published[1].second < published[2].second)
        assertEquals(true, owner.named("ready").single().third!!["resync"])
    }

    @Test
    fun `older ticks are dropped, streams belong to their owner and resume with a snapshot`() {
        share = true
        ingest.ingest(listOf(tick("e1", "71200", 5)))
        ingest.ingest(listOf(tick("e2", "70000", 4)))
        assertEquals(BigDecimal("71200"), store.quotes[samsung]!!.price)
        val first = RecordingChannel()
        val id = hub.open("u1", null, first)
        assertThrows<StreamNotFound> { hub.replace("u2", id, emptyList(), 100) }
        hub.replace("u1", id, listOf(Feed(samsung, Channel.QUOTE)), 100)
        assertEquals(true, first.named("quote").single().third!!["snapshot"])
        first.open = false
        hub.ping()
        val again = RecordingChannel()
        assertEquals(id, hub.open("u1", "$id:7", again))
        assertEquals(false, again.named("ready").single().third!!["resync"])
        assertEquals(1, again.named("quote").size)
        assertFalse(hub.open("u2", "$id:7", RecordingChannel()) == id, "another user cannot take over the stream")
    }

    @Test
    fun `no ticks and no live broker turn a symbol STALE, the next tick makes it LIVE again`() {
        share = true
        val channel = RecordingChannel()
        val id = hub.open("u1", null, channel)
        hub.replace("u1", id, listOf(Feed(samsung, Channel.QUOTE)), 100)
        ingest.ingest(listOf(tick("e1", "71200", 1)))
        clock.now = clock.now.plusSeconds(5)
        broker.lastFrameAt = clock.now
        freshness.check()
        assertEquals(clock.now, store.verified[samsung], "broker alive and subscription active: verifiedAt moves on")
        broker.connected = false
        clock.now = clock.now.plusSeconds(11)
        freshness.check()
        assertEquals("STALE", store.states[samsung])
        assertEquals("STALE", channel.named("freshness").last().third!!["state"])
        // R-8: freshness carries the same `key` (`DOMESTIC:005930`) as the quote event.
        assertEquals(samsung.id, channel.named("freshness").last().third!!["key"])
        ingest.ingest(listOf(tick("e2", "71300", 20)))
        assertEquals("LIVE", channel.named("freshness").last().third!!["state"])
    }

    @Test
    fun `an old trade is dropped from market_quote too, and no later seq is spent on it (R-2)`() {
        ingest.ingest(listOf(tick("a", "71000", 5)))
        ingest.ingest(listOf(tick("b", "70000", 3)))
        ingest.ingest(listOf(tick("c", "71500", 6), tick("d", "69000", 4)))
        assertEquals(listOf("71000", "71500"), publishedPrices)
        assertTrue(published[0].second < published[1].second)
        assertEquals("71500", store.latest(samsung)!!.price.toPlainString())
    }

    @Test
    fun `a snapshot sends the stored state, so a STALE symbol never shows as LIVE (R-5)`() {
        ingest.ingest(listOf(tick("a", "71000", 5)))
        store.state(samsung, "STALE")
        val screen = RecordingChannel()
        val stream = hub.open("owner", null, screen)
        hub.replace("owner", stream, listOf(Feed(samsung, Channel.QUOTE)), 100)
        assertEquals("STALE", screen.named("quote").single().third!!["state"])
        assertEquals("CLOSED", QuoteViews.of(store.latest(samsung)!!.copy(state = "CLOSED"))["state"])
    }
}
