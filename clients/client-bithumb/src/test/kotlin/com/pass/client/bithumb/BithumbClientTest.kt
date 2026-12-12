package com.pass.client.bithumb

import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** Fake answers only; api.bithumb.com is never called (06 6-14 테스트). Bodies follow the 현재가-조회 / 호가-조회 examples. */
class BithumbClientTest {
    private val reader = JsonMapper.builder().build().readerFor(JsonNode::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
    private val clock = MutableClock(Instant.parse("2026-12-11T01:00:00.100Z"))
    private val calls = mutableListOf<Pair<BithumbEndpoint, Map<String, String>>>()
    private val answers = ArrayDeque<BithumbReply>()
    private val client = BithumbClient({ endpoint, query -> calls += endpoint to query; answers.removeFirst() }, BithumbRateGuard(clock))

    private fun reply(status: Int, json: String) = BithumbReply(status, reader.readValue(json))

    private val ticker = """[{"market":"KRW-BTC","trade_timestamp":1524047020000,"opening_price":8450000,"high_price":8679000,
        "low_price":8445000,"trade_price":8621000,"prev_closing_price":8450000,"acc_trade_volume":12603.53386105}]"""

    @Test
    fun `ticker keeps exact decimals, timestamps may be numbers or strings`() {
        answers += reply(200, ticker)
        val t = client.ticker("KRW-BTC")
        assertEquals(BithumbEndpoint.TICKER to mapOf("markets" to "KRW-BTC"), calls.single())
        assertEquals(BigDecimal("12603.53386105"), t.accTradeVolume)
        assertEquals(Instant.ofEpochMilli(1524047020000), t.tradeTimestamp)
        answers += reply(200, ticker.replace("1524047020000", "\"1524047020000\""))
        assertEquals(Instant.ofEpochMilli(1524047020000), client.ticker("KRW-BTC").tradeTimestamp)
    }

    @Test
    fun `orderbook has no count or level and keeps tiny sizes`() {
        answers += reply(200, """[{"market":"KRW-BTC","timestamp":"1529910247984","total_ask_size":8.83621228,"total_bid_size":2.43976741,
            "orderbook_units":[{"ask_price":6956000,"bid_price":6954000,"ask_size":0.24078656,"bid_size":0.00000001}]}]""")
        val book = client.orderbook("KRW-BTC")
        assertEquals(mapOf("markets" to "KRW-BTC"), calls.single().second)
        assertEquals("0.00000001", book.units.single().bidSize.toPlainString())
        assertEquals(Instant.ofEpochMilli(1529910247984), book.timestamp)
    }

    @Test
    fun `an unknown pair answered with 200 and an error body is INVALID_SYMBOL, a malformed pair never leaves`() {
        answers += reply(200, """{"error":{"name":404,"message":"Code not found"}}""")
        assertEquals(BithumbErrorKind.INVALID_SYMBOL, assertThrows<BithumbFailure> { client.ticker("KRW-ZZZZ") }.kind)
        answers += reply(400, """{"error":{"name":"invalid_parameter","message":"x"}}""")
        assertEquals(BithumbErrorKind.UPSTREAM_HTTP_ERROR, assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }.kind)
        answers += reply(200, "[]")
        assertEquals(BithumbErrorKind.INVALID_SYMBOL, assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }.kind)
        answers += reply(200, """[{"market":"KRW-BTC","trade_price":null}]""")
        assertEquals(BithumbErrorKind.INVALID_RESPONSE, assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }.kind)
        listOf("krw-btc", "BTC-ETH", "KRW-BTC,KRW-ETH", "KRW-BTC&x=1").forEach { assertThrows<IllegalArgumentException> { client.ticker(it) } }
        assertEquals(4, calls.size)
    }

    @Test
    fun `429 pauses the category with a doubling wait, the other category goes on`() {
        answers += reply(429, "{}")
        assertEquals(BithumbErrorKind.RATE_LIMITED, assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }.kind)
        assertEquals(BithumbErrorKind.RATE_LIMITED, assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }.kind)
        answers += reply(200, """[{"market":"KRW-BTC","timestamp":1,"orderbook_units":[]}]""")
        client.orderbook("KRW-BTC")
        clock.now = clock.now.plusSeconds(1)
        answers += reply(429, "{}")
        assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }
        clock.now = clock.now.plusSeconds(1)
        assertEquals(1L, assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }.retryAfterSeconds, "the second pause is 2 s")
        assertEquals(3, calls.size)
    }

    @Test
    fun `150 calls per second per category at most`() {
        repeat(150) { answers += reply(200, ticker); client.ticker("KRW-BTC") }
        assertEquals(BithumbErrorKind.RATE_LIMITED, assertThrows<BithumbFailure> { client.ticker("KRW-BTC") }.kind)
        assertEquals(150, calls.size)
    }

    class MutableClock(var now: Instant) : Clock() {
        override fun instant(): Instant = now
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId?): Clock = this
    }
}
