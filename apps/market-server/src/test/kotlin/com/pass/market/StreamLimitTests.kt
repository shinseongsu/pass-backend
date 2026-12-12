package com.pass.market

import com.pass.contracts.internal.broker.BrokerSubscriptionLimits
import com.pass.market.application.MarketLog
import com.pass.market.application.QuoteViews
import com.pass.market.application.StreamHub
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Security review round 3 (S-11, S-12): one user cannot hold unlimited streams or push the broker list past its cap. */
class StreamLimitTests {
    private val clock = MutableClock(Instant.parse("2026-12-09T01:00:00Z"))
    private val broker = FakeBroker()
    private val manager = manager(broker, clock)
    private val settings = SourceSettings { listOf(SourceSetting("KIS", 1, true, true, emptySet(), "KIS")) }
    private val hub = StreamHub(manager, MemoryStore(), settings, { QuoteViews.of(it) }, clock, MarketLog())

    // Format-valid made-up codes are enough: the market only checks the shape (`Q?[0-9A-Z]{6}`).
    private fun feeds(from: Int) = (from until from + 100).flatMap { n ->
        val key = SymbolKey.of("DOMESTIC", "A%05d".format(n))!!
        listOf(Feed(key, Channel.QUOTE), Feed(key, Channel.ORDERBOOK))
    }

    @Test
    fun `a seventh stream of the same user ends that user's oldest stream`() {
        val channels = List(7) { RecordingChannel() }
        val ids = channels.map { hub.open("u1", null, it) }
        hub.open("u2", null, RecordingChannel())
        assertEquals(7, hub.count(), "six for u1 and one for u2")
        assertFalse(channels[0].open, "the oldest stream was closed")
        assertTrue(channels.drop(1).all { it.open })
        assertFalse(hub.open("u1", "${ids[0]}:3", RecordingChannel()) == ids[0], "the ended stream cannot be resumed")
    }

    @Test
    fun `lost streams in their grace count too and go first`() {
        val lost = RecordingChannel()
        val lostId = hub.open("u1", null, lost)
        hub.replace("u1", lostId, feeds(0), 100)
        hub.disconnected(lostId, lost)
        val open = List(6) { RecordingChannel() }.onEach { hub.open("u1", null, it) }
        assertEquals(6, hub.count())
        assertTrue(open.all { it.open }, "the lost stream made room, no open one was closed")
        assertFalse(hub.open("u1", "$lostId:2", RecordingChannel()) == lostId, "the lost stream is gone")
    }

    @Test
    fun `the list sent to the broker never exceeds the broker's cap`() {
        repeat(6) { n ->
            val id = hub.open("u$n", null, RecordingChannel())
            hub.replace("u$n", id, feeds(n * 100), 100)
        }
        assertEquals(1200, manager.wanted().size)
        assertTrue(broker.sent.all { it.size <= BrokerSubscriptionLimits.MAX_ITEMS })
        assertEquals(BrokerSubscriptionLimits.MAX_ITEMS, broker.sent.last().size)
    }
}
