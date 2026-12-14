package com.pass.market

import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.Holder
import com.pass.market.domain.SymbolKey
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class SubscriptionTests {
    private val clock = MutableClock(Instant.parse("2026-12-09T01:00:00Z"))
    private val samsung = Feed(SymbolKey.of("DOMESTIC", "005930")!!, Channel.QUOTE)
    private val hynix = Feed(SymbolKey.of("DOMESTIC", "000660")!!, Channel.QUOTE)
    private val viewer = Holder(Holder.Type.VIEWER, "s1")

    @Test
    fun `a feed stays wanted for 30 seconds after its last holder leaves`() {
        val broker = FakeBroker()
        val manager = manager(broker, clock)
        manager.replace(viewer, listOf(samsung, hynix))
        manager.replace(viewer, listOf(samsung))
        assertEquals(1, broker.sent.size, "the grace keeps 000660, so nothing changed for the broker")
        clock.now = clock.now.plusSeconds(29)
        manager.tick()
        assertEquals(listOf(samsung, hynix), manager.wanted())
        clock.now = clock.now.plusSeconds(1)
        manager.tick()
        assertEquals(listOf(samsung), broker.sent.last())
        assertEquals("REALTIME", manager.mode(samsung))
    }

    @Test
    fun `strategies come first, the whole list is sent again every 30 seconds, closed markets are left out`() {
        val broker = FakeBroker()
        val manager = manager(broker, clock)
        manager.replace(viewer, listOf(samsung))
        manager.replace(Holder(Holder.Type.STRATEGY, "momentum"), listOf(hynix))
        assertEquals(listOf(hynix, samsung), broker.sent.last())
        val count = broker.sent.size
        clock.now = clock.now.plusSeconds(31)
        manager.tick()
        assertEquals(count + 1, broker.sent.size)
        val closed = FakeBroker()
        manager(closed, clock, open = false).replace(viewer, listOf(samsung))
        assertEquals(emptyList(), closed.sent.last())
    }

    @Test
    fun `a strategy lease keeps its symbols until it is not renewed, then market drops them itself`() {
        val broker = FakeBroker()
        val manager = manager(broker, clock)
        val strategy = Holder(Holder.Type.STRATEGY, "strategy-server")
        manager.lease(strategy, listOf(samsung), java.time.Duration.ofSeconds(60))
        assertEquals(listOf(samsung), broker.sent.last())
        assertEquals(listOf(samsung), manager.leased(strategy))
        clock.now = clock.now.plusSeconds(40)
        manager.lease(strategy, listOf(samsung, hynix), java.time.Duration.ofSeconds(60))
        clock.now = clock.now.plusSeconds(59)
        manager.tick()
        assertEquals(listOf(samsung, hynix), manager.leased(strategy))
        clock.now = clock.now.plusSeconds(1)
        manager.tick()
        assertEquals(emptyList(), manager.leased(strategy))
        // 30 seconds of grace like any holder, then the broker list is empty.
        clock.now = clock.now.plusSeconds(30)
        manager.tick()
        assertEquals(emptyList(), broker.sent.last())
    }

    @Test
    fun `broker statuses become screen modes`() {
        val broker = FakeBroker().apply { status = { if (it == samsung) "REJECTED_LIMIT" else "POLLING" } }
        val manager = manager(broker, clock)
        manager.replace(viewer, listOf(samsung, hynix))
        assertEquals("REJECTED", manager.mode(samsung))
        assertEquals("POLLING", manager.mode(hynix))
    }
}
