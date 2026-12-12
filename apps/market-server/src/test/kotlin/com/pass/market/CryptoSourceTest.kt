package com.pass.market

import com.pass.contracts.ContractExamples
import com.pass.market.application.MarketLog
import com.pass.market.application.OrderBookService
import com.pass.market.application.QuoteService
import com.pass.market.application.QuoteUnavailable
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.OrderBookFeed
import com.pass.market.application.port.QuoteFeed
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.OrderBook
import com.pass.market.domain.PriceStep
import com.pass.market.domain.Quote
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import com.pass.market.infrastructure.broker.UpbitQuoteFeed
import com.pass.support.internalapi.InternalClient
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

/** Coins go to the crypto sources only, in their own order (04 2-1 `markets`, 06 6-14). Fakes only. */
class CryptoSourceTest {
    private var now = Instant.parse("2026-12-11T01:00:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
    }
    private val coin = SymbolKey.of("CRYPTO", "KRW-BTC")!!
    private val stock = SymbolKey.of("DOMESTIC", "005930")!!
    private val asked = mutableListOf<String>()
    private val down = mutableSetOf<String>()
    private val store = object : QuoteStore {
        override fun latest(key: SymbolKey): Quote? = null
        override fun save(quote: Quote, shared: Boolean) = Unit
    }

    private inner class Fake(override val sourceId: String) : QuoteFeed, OrderBookFeed {
        override fun fetch(key: SymbolKey): Quote = answer("$sourceId:quote") {
            Quote(key, "KRW", BigDecimal("148601000"), BigDecimal("148737000"), null, null, null, null, sourceId, "${sourceId}_REST", now)
        }

        override fun orderBook(key: SymbolKey): OrderBook = answer("$sourceId:book") {
            OrderBook(key, listOf(PriceStep(BigDecimal("148520000"), BigDecimal("0.00000001"))), emptyList(), now, "${sourceId}_REST", sourceId)
        }

        private fun <T> answer(name: String, value: () -> T): T {
            asked += name
            if (sourceId in down) throw QuoteFeedFailure(FeedFailureKind.UNAVAILABLE, sourceId, "RATE_LIMITED")
            return value()
        }
    }

    private val feeds = listOf("KIS", "UPBIT", "BITHUMB").map { Fake(it) }
    private fun setting(id: String, priority: Int, markets: Set<QuoteMarket>, share: Boolean = true) =
        SourceSetting(id, priority, true, share, setOf("owner"), id, markets = markets)
    private val settings = listOf(setting("KIS", 1, QuoteMarket.STOCKS), setting("UPBIT", 1, setOf(QuoteMarket.CRYPTO)),
        setting("BITHUMB", 2, setOf(QuoteMarket.CRYPTO)))
    private fun quotes(vararg s: SourceSetting) = QuoteService(feeds, store, SourceSettings { s.toList() }, Duration.ofSeconds(3), clock, MarketLog())
    // KIS has no order book feed in market-server (only the crypto adapters implement OrderBookFeed).
    private fun books(vararg s: SourceSetting) = OrderBookService(feeds.filter { it.sourceId != "KIS" }, SourceSettings { s.toList() }, Duration.ofSeconds(1), clock, MarketLog())

    @Test
    fun `a pair asks Upbit then Bithumb and never KIS, a stock never asks an exchange`() {
        val service = quotes(*settings.toTypedArray())
        assertThat(service.quote(coin, "u1").quote.sourceId).isEqualTo("UPBIT")
        down += "UPBIT"
        assertThat(service.quote(coin, "u1").quote.sourceId).isEqualTo("BITHUMB")
        assertThat(service.quote(stock, "u1").quote.sourceId).isEqualTo("KIS")
        assertThat(asked).containsExactly("UPBIT:quote", "UPBIT:quote", "BITHUMB:quote", "KIS:quote")
    }

    @Test
    fun `with the default settings (not shared) only the owners see coins`() {
        val service = quotes(setting("KIS", 1, QuoteMarket.STOCKS), setting("UPBIT", 1, setOf(QuoteMarket.CRYPTO), share = false),
            setting("BITHUMB", 2, setOf(QuoteMarket.CRYPTO), share = false))
        assertThatThrownBy { service.quote(coin, "someone") }.isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.code).isEqualTo("NO_SHAREABLE_SOURCE") }
        assertThat(asked).isEmpty()
        assertThat(service.quote(coin, "owner").quote.sourceId).isEqualTo("UPBIT")
    }

    @Test
    fun `order book falls back, reuses a fresh answer and is unavailable for stocks`() {
        val service = books(*settings.toTypedArray())
        down += "UPBIT"
        val first = service.orderBook(coin, "u1")
        assertThat(first.book.sourceId).isEqualTo("BITHUMB")
        assertThat(first.cached).isFalse()
        assertThat(service.orderBook(coin, "u1").cached).isTrue()
        now = now.plusSeconds(2)
        down.clear()
        assertThat(service.orderBook(coin, "u1").book.sourceId).isEqualTo("UPBIT")
        assertThat(asked).containsExactly("UPBIT:book", "BITHUMB:book", "UPBIT:book")
        assertThatThrownBy { books(settings[0]).orderBook(stock, "u1") }
            .isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.code).isEqualTo("ORDERBOOK_UNAVAILABLE") }
    }

    @Test
    fun `the Upbit feed reads the shared contract examples`() {
        val mapper = JsonMapper.builder().findAndAddModules().build()
        val paths = mutableListOf<String>()
        val client = object : InternalClient {
            override val target = "broker-upbit-server"
            override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T {
                paths += path
                return mapper.readValue(ContractExamples.internal("broker-upbit-server", if ("orderbooks" in path) "orderbook" else "quote"), type)
            }
            override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = error("unused")
        }
        val feed = UpbitQuoteFeed(client)
        val quote = feed.fetch(coin)
        assertThat(quote.volume).isEqualByComparingTo("212.38911576")
        assertThat(quote.change).isEqualByComparingTo("-136000")
        val book = feed.orderBook(coin)
        assertThat(book.bids.last().quantity.toPlainString()).isEqualTo("0.00000001")
        assertThat(paths).containsExactly("/internal/v1/broker/quotes/CRYPTO/KRW-BTC", "/internal/v1/broker/orderbooks/CRYPTO/KRW-BTC")
        assertThatThrownBy { feed.fetch(SymbolKey.of("CRYPTO", "KRW-ETH")!!) }.isInstanceOf(QuoteFeedFailure::class.java)
    }
}
