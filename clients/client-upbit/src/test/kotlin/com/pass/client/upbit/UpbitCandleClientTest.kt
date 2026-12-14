package com.pass.client.upbit

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper

/** Fake answers only (06 6-14 테스트); bodies follow the list-candles-days / list-candles-minutes examples. */
class UpbitCandleClientTest {
    private val reader = JsonMapper.builder().build().readerFor(tools.jackson.databind.JsonNode::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
    private val clock = UpbitClientTest.MutableClock(Instant.parse("2026-12-11T01:00:00.100Z"))
    private val calls = mutableListOf<Pair<UpbitEndpoint, Map<String, String>>>()
    private val answers = ArrayDeque<UpbitReply>()
    private val pauses = mutableListOf<Long>()
    private val client = UpbitCandleClient({ endpoint, query -> calls += endpoint to query; answers.removeFirst() }, UpbitRateGuard(clock),
        { pauses += it; clock.now = clock.now.plusMillis(it) })

    private fun minute(utc: String, close: String) = """{"market":"KRW-BTC","candle_date_time_utc":"$utc","candle_date_time_kst":"${
        java.time.LocalDateTime.parse(utc).plusHours(9)}","opening_price":145831000,"high_price":145831000,"low_price":145752000,
        "trade_price":$close,"timestamp":1751327999833,"candle_acc_trade_price":1.5,"candle_acc_trade_volume":0.1,"unit":1}"""

    private fun reply(rows: List<String>) = UpbitReply(200, reader.readValue("[${rows.joinToString(",")}]"), "group=candle; min=600; sec=9")

    @Test
    fun `minute candles come oldest first with exact closes and pages move to the oldest start`() {
        val start = java.time.LocalDateTime.parse("2026-12-10T00:00:00")
        answers += reply((0 until 200).map { minute(start.plusMinutes(300L - it).toString(), "145759000.5") })
        answers += reply((0 until 5).map { minute(start.plusMinutes(100L - it).toString(), "145759000") })
        val from = Instant.parse("2026-12-10T01:38:00Z")
        val candles = client.candles("KRW-BTC", UpbitCandleClient.Size.MINUTE, from, Instant.parse("2026-12-10T06:00:00Z"), 5)
        assertEquals(UpbitEndpoint.CANDLES_MINUTES_1, calls[0].first)
        assertEquals(mapOf("market" to "KRW-BTC", "to" to "2026-12-10T06:00:00Z", "count" to "200"), calls[0].second)
        assertEquals("2026-12-10T01:41:00Z", calls[1].second["to"])
        assertEquals(from, candles.first().startUtc)
        assertEquals(BigDecimal("145759000.5"), candles.last().close)
        assertEquals(200 + 3, candles.size)
    }

    @Test
    fun `day candles keep the KST start and a used-up second waits instead of failing`() {
        val guard = UpbitRateGuard(clock)
        repeat(10) { guard.acquire("candle") }
        val waiting = UpbitCandleClient({ endpoint, query -> calls += endpoint to query; answers.removeFirst() }, guard,
            { pauses += it; clock.now = clock.now.plusMillis(it) })
        answers += reply(listOf(minute("2026-12-09T00:00:00", "64000000")))
        val day = waiting.candles("KRW-BTC", UpbitCandleClient.Size.DAY, Instant.parse("2026-12-01T00:00:00Z"), Instant.parse("2026-12-11T00:00:00Z"), 2).single()
        assertEquals(UpbitEndpoint.CANDLES_DAYS, calls.single().first)
        assertEquals("2026-12-09T09:00", day.startKst.toString())
        assertEquals(listOf(1_000L), pauses)
    }

    @Test
    fun `an unreadable answer is INVALID_RESPONSE and a bad pair never leaves`() {
        answers += UpbitReply(200, reader.readValue("""[{"market":"KRW-BTC"}]"""), null)
        val failure = assertThrows<UpbitFailure> {
            client.candles("KRW-BTC", UpbitCandleClient.Size.DAY, Instant.EPOCH, Instant.parse("2026-12-11T00:00:00Z"), 1)
        }
        assertEquals(UpbitErrorKind.INVALID_RESPONSE, failure.kind)
        assertThrows<IllegalArgumentException> { client.candles("BTC-ETH", UpbitCandleClient.Size.DAY, Instant.EPOCH, Instant.EPOCH, 1) }
    }
}
