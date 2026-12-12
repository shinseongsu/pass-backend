package com.pass.market

import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.contracts.redis.QuoteVisibility
import com.pass.market.application.MarketLog
import com.pass.market.application.QuoteService
import com.pass.market.application.QuoteUnavailable
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.QuoteFeed
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Quote
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class QuoteServiceTest {
    private val now = Instant.parse("2026-12-09T01:00:00Z")
    private val clock = Clock.fixed(now, ZoneOffset.UTC)
    private val key = SymbolKey.of("DOMESTIC", "005930")!!
    private val asked = mutableListOf<String>()
    private val saved = mutableMapOf<String, Quote>()
    private val savedShared = mutableMapOf<String, Boolean>()
    private val store = object : QuoteStore {
        override fun latest(key: SymbolKey) = saved[key.id]
        override fun save(quote: Quote, shared: Boolean) { saved[quote.key.id] = quote; savedShared[quote.key.id] = shared }
    }

    private fun quote(source: String, at: Instant = now) =
        Quote(key, "KRW", BigDecimal("71200"), BigDecimal("71500"), null, null, null, null, source, "${source}_REST", at)

    private fun feed(id: String, failure: FeedFailureKind? = null) = object : QuoteFeed {
        override val sourceId = id
        override fun fetch(key: SymbolKey): Quote {
            asked += id
            if (failure != null) throw QuoteFeedFailure(failure, id, "test")
            return quote(id)
        }
    }

    private fun setting(id: String, priority: Int, share: Boolean = true, owners: Set<String> = emptySet(), enabled: Boolean = true) =
        SourceSetting(id, priority, enabled, share, owners, "$id 출처")

    private fun service(feeds: List<QuoteFeed>, vararg settings: SourceSetting) =
        QuoteService(feeds, store, SourceSettings { settings.toList() }, Duration.ofSeconds(3), clock, MarketLog())

    @Test
    fun `asks sources in priority order and falls back when one fails`() {
        val service = service(listOf(feed("TOSS"), feed("KIS", FeedFailureKind.UNAVAILABLE)), setting("TOSS", 2), setting("KIS", 1))
        val view = service.quote(key, "u1")
        assertThat(asked).containsExactly("KIS", "TOSS")
        assertThat(view.quote.sourceId).isEqualTo("TOSS")
        assertThat(view.attribution).isEqualTo("TOSS 출처")
        assertThat(view.quote.change).isEqualByComparingTo("-300")
        assertThat(view.quote.changeRate).isEqualByComparingTo("-0.42")
    }

    @Test
    fun `a source that may not be shown is used only for its key owners`() {
        val service = service(listOf(feed("TOSS"), feed("KIS")), setting("TOSS", 1, share = false, owners = setOf("owner")), setting("KIS", 2))
        assertThat(service.quote(key, "someone").quote.sourceId).isEqualTo("KIS")
        saved.clear()
        assertThat(service.quote(key, "owner").quote.sourceId).isEqualTo("TOSS")
        // The owner's TOSS value in Redis must not reach anyone else.
        assertThat(service.quote(key, "someone").cached).isFalse()
        assertThatThrownBy { service(listOf(feed("TOSS")), setting("TOSS", 1, share = false)).quote(key, "someone") }
            .isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.code).isEqualTo("NO_SHAREABLE_SOURCE") }
    }

    @Test
    fun `the key owner's Toss value is stored as OWNER_ONLY from TOSS, which own-account balances and fills refuse (G-1)`() {
        val service = service(listOf(feed("TOSS")), setting("TOSS", 1, share = false, owners = setOf("owner")))
        service.quote(key, "owner")
        val stored = saved.getValue(key.id)
        val visibility = if (savedShared.getValue(key.id)) QuoteVisibility.SHARED else QuoteVisibility.OWNER_ONLY
        assertThat(stored.sourceId).isEqualTo("TOSS")
        assertThat(visibility).isEqualTo(QuoteVisibility.OWNER_ONLY)
        // account (9-c) and broker-virtual read Redis / market.quote through this rule (사용자 결정 2026-12-09).
        assertThat(OwnAccountQuoteUse.allows(stored.sourceId, visibility.name, OwnAccountQuoteUse.DEFAULTS)).isFalse()
        assertThat(OwnAccountQuoteUse.allows("KIS", QuoteVisibility.OWNER_ONLY.name, OwnAccountQuoteUse.DEFAULTS)).isTrue()
    }

    @Test
    fun `a fresh stored quote is reused, an old one is fetched again`() {
        val service = service(listOf(feed("KIS")), setting("KIS", 1))
        saved[key.id] = quote("KIS", now.minusSeconds(2))
        assertThat(service.quote(key, null).cached).isTrue()
        saved[key.id] = quote("KIS", now.minusSeconds(10))
        assertThat(service.quote(key, null).cached).isFalse()
        assertThat(asked).containsExactly("KIS")
    }

    @Test
    fun `not found everywhere is 404, otherwise 503, disabled sources are never asked`() {
        val notFound = service(listOf(feed("KIS", FeedFailureKind.NOT_FOUND)), setting("KIS", 1), setting("TOSS", 2, enabled = false))
        assertThatThrownBy { notFound.quote(key, null) }.isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.status).isEqualTo(404) }
        val down = service(listOf(feed("KIS", FeedFailureKind.UNAVAILABLE)), setting("KIS", 1))
        assertThatThrownBy { down.quote(key, null) }.isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.code).isEqualTo("QUOTE_UNAVAILABLE") }
        assertThat(asked).containsExactly("KIS", "KIS")
    }

    @Test
    fun `several symbols answer one by one`() {
        val service = service(listOf(feed("KIS")), setting("KIS", 1))
        val results = service.quotes(listOf(key, SymbolKey.of("OVERSEAS", "NASD.AAPL")!!), null)
        assertThat(results).allMatch { it.isSuccess }
    }
}
