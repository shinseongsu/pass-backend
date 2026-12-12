package com.pass.client.upbit

import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper

/** Fake answers only; api.upbit.com is never called (06 6-14 테스트). Bodies follow the list-tickers / list-orderbooks examples. */
class UpbitClientTest {
    private val reader = JsonMapper.builder().build().readerFor(tools.jackson.databind.JsonNode::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
    private val clock = MutableClock(Instant.parse("2026-12-11T01:00:00.100Z"))
    private val calls = mutableListOf<Pair<UpbitEndpoint, Map<String, String>>>()
    private val answers = ArrayDeque<UpbitReply>()
    private val client = UpbitClient({ endpoint, query -> calls += endpoint to query; answers.removeFirst() }, UpbitRateGuard(clock))

    private fun reply(status: Int, json: String, remaining: String? = "group=ticker; min=600; sec=9") = UpbitReply(status, reader.readValue(json), remaining)

    private val ticker = """[{"market":"KRW-BTC","trade_timestamp":1751606040365,"opening_price":148737000,"high_price":149360000,
        "low_price":148288000,"trade_price":148601000.00000000,"prev_closing_price":148737000,"acc_trade_volume":212.38911576}]"""

    @Test
    fun `ticker keeps exact decimals and sends only the pair`() {
        answers += reply(200, ticker)
        val t = client.ticker("KRW-BTC")
        assertEquals(UpbitEndpoint.TICKER to mapOf("markets" to "KRW-BTC"), calls.single())
        assertEquals("148601000.00000000", t.tradePrice.toPlainString())
        assertEquals(BigDecimal("212.38911576"), t.accTradeVolume)
        assertEquals(Instant.ofEpochMilli(1751606040365), t.tradeTimestamp)
    }

    @Test
    fun `orderbook asks count and keeps tiny sizes`() {
        answers += reply(200, """[{"market":"KRW-BTC","timestamp":1751606867762,"total_ask_size":1,"total_bid_size":1,"level":0,
            "orderbook_units":[{"ask_price":148520000,"bid_price":148490000,"ask_size":0.0134662,"bid_size":6.74e-05}]}]""", "group=orderbook; min=600; sec=9")
        val book = client.orderbook("KRW-BTC", 15)
        assertEquals(mapOf("markets" to "KRW-BTC", "count" to "15"), calls.single().second)
        assertEquals("0.0000674", book.units.single().bidSize.toPlainString())
    }

    @Test
    fun `404 is an unknown pair, a malformed pair never leaves, an unreadable row is invalid`() {
        answers += reply(404, """{"error":{"name":404,"message":"Code not found"}}""")
        assertEquals(UpbitErrorKind.INVALID_SYMBOL, assertThrows<UpbitFailure> { client.ticker("KRW-ZZZZ") }.kind)
        listOf("KRW-btc", "BTC-ETH", "KRW-BTC,KRW-ETH", "KRW-BTC&x=1").forEach { assertThrows<IllegalArgumentException> { client.ticker(it) } }
        answers += reply(200, """[{"market":"KRW-BTC","trade_price":"x"}]""")
        assertEquals(UpbitErrorKind.INVALID_RESPONSE, assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }.kind)
        assertEquals(2, calls.size)
    }

    @Test
    fun `sec=0 and 429 stop the group for the second, other groups go on`() {
        answers += reply(200, ticker, "group=ticker; min=600; sec=0")
        client.ticker("KRW-BTC")
        assertEquals(UpbitErrorKind.RATE_LIMITED, assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }.kind)
        answers += reply(200, """[{"market":"KRW-BTC","timestamp":1,"orderbook_units":[]}]""", "group=orderbook; min=600; sec=5")
        client.orderbook("KRW-BTC", 1)
        clock.now = clock.now.plusSeconds(1)
        answers += reply(429, """{"error":{"name":429}}""")
        assertEquals(UpbitErrorKind.RATE_LIMITED, assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }.kind)
        assertEquals(UpbitErrorKind.RATE_LIMITED, assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }.kind)
        assertEquals(3, calls.size, "nothing was sent while paused")
    }

    @Test
    fun `ten calls per second at most`() {
        repeat(10) { answers += reply(200, ticker); client.ticker("KRW-BTC") }
        assertEquals(UpbitErrorKind.RATE_LIMITED, assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }.kind)
        clock.now = clock.now.plusSeconds(1)
        answers += reply(200, ticker)
        client.ticker("KRW-BTC")
        assertEquals(11, calls.size)
    }

    @Test
    fun `418 stops every call for a pause that doubles, a normal answer resets it`() {
        answers += reply(418, "{}")
        assertEquals(UpbitErrorKind.BLOCKED, assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }.kind)
        assertEquals(UpbitErrorKind.BLOCKED, assertThrows<UpbitFailure> { client.orderbook("KRW-BTC", 1) }.kind)
        clock.now = clock.now.plus(Duration.ofSeconds(31))
        answers += reply(418, "{}")
        val second = assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }
        assertEquals(60L, second.retryAfterSeconds)
        clock.now = clock.now.plus(Duration.ofSeconds(61))
        answers += reply(200, ticker)
        client.ticker("KRW-BTC")
        clock.now = clock.now.plusSeconds(1)
        answers += reply(418, "{}")
        assertEquals(30L, assertThrows<UpbitFailure> { client.ticker("KRW-BTC") }.retryAfterSeconds)
        assertEquals(4, calls.size)
    }

    class MutableClock(var now: Instant) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
    }
}
