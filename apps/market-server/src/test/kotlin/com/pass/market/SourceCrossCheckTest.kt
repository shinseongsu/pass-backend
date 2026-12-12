package com.pass.market

import com.pass.market.application.MarketLog
import com.pass.market.application.SourceCrossCheck
import com.pass.market.application.port.QuoteFeed
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.Holder
import com.pass.market.domain.Quote
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class SourceCrossCheckTest {
    private val clock = MutableClock(Instant.parse("2026-12-09T01:00:00Z"))
    private val key = SymbolKey.of("DOMESTIC", "005930")!!
    private val store = MemoryStore()
    private val gaps = mutableListOf<Triple<String, String, Double>>()
    private var tossPrice = "72720"
    private val toss = object : QuoteFeed {
        override val sourceId = "TOSS"
        override fun fetch(key: SymbolKey) = Quote(key, "KRW", BigDecimal(tossPrice), null, null, null, null, null, "TOSS", "TOSS_REST", clock.now)
    }

    private fun check(compare: Boolean) {
        val manager = manager(FakeBroker(), clock).apply { replace(Holder(Holder.Type.VIEWER, "s"), listOf(Feed(key, Channel.QUOTE))) }
        val settings = SourceSettings { listOf(SourceSetting("KIS", 1, true, true, emptySet(), "KIS"), SourceSetting("TOSS", 2, false, false, emptySet(), "토스", compare)) }
        SourceCrossCheck(manager, store, listOf(toss), settings, { _, shown, other, ratio -> gaps += Triple(shown, other, ratio) }, clock, MarketLog()).run()
    }

    @Test
    fun `a compare source is read in the background and its gap recorded, the stored value is kept`() {
        store.save(Quote(key, "KRW", BigDecimal("72000"), null, null, null, null, null, "KIS", "KIS_WS", clock.now), false)
        check(compare = true)
        assertEquals("KIS" to "TOSS", gaps.single().first to gaps.single().second)
        assertEquals(0.01, gaps.single().third, 1e-9)
        assertEquals(BigDecimal("72000"), store.quotes[key]!!.price)
        check(compare = false)
        assertEquals(1, gaps.size, "sources not marked compare are never asked")
    }
}
