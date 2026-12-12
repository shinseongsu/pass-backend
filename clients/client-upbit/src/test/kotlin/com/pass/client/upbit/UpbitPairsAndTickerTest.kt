package com.pass.client.upbit

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** 19-d: pair list (list-trading-pairs example) and WebSocket ticker messages (websocket-ticker example). Fake data only. */
class UpbitPairsAndTickerTest {
    private val mapper = JsonMapper.builder().build()
    private val reader = mapper.readerFor(JsonNode::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
    private val calls = mutableListOf<Pair<UpbitEndpoint, Map<String, String>>>()

    @Test
    fun `KRW pairs come with 유의 and the 주의 kinds that are on, other markets are dropped`() {
        val body = """[{"market":"KRW-BTC","korean_name":"비트코인","english_name":"Bitcoin","market_event":{"warning":false,"caution":{
            "PRICE_FLUCTUATIONS":false,"TRADING_VOLUME_SOARING":false}}},
            {"market":"KRW-ETH","korean_name":"이더리움","english_name":"Ethereum","market_event":{"warning":true,"caution":{
            "PRICE_FLUCTUATIONS":true,"GLOBAL_PRICE_DIFFERENCES":true,"DEPOSIT_AMOUNT_SOARING":false}}},
            {"market":"BTC-ETH","korean_name":"이더리움","english_name":"Ethereum"}]"""
        val client = UpbitClient({ endpoint, query -> calls += endpoint to query; UpbitReply(200, reader.readValue(body), "group=market; sec=9") },
            UpbitRateGuard(java.time.Clock.systemUTC()))
        val pairs = client.krwPairs()
        assertEquals(UpbitEndpoint.MARKET_ALL to mapOf("is_details" to "true"), calls.single())
        assertEquals(listOf("KRW-BTC", "KRW-ETH"), pairs.map { it.market })
        assertEquals(UpbitPair("KRW-ETH", "이더리움", "Ethereum", true, listOf("GLOBAL_PRICE_DIFFERENCES", "PRICE_FLUCTUATIONS")), pairs[1])
    }

    @Test
    fun `a ticker keeps exact decimals, a status line and errors are told apart`() {
        val text = """{"type":"ticker","code":"KRW-BTC","opening_price":109165000.0,"high_price":110117000.0,"low_price":108958000.0,
            "trade_price":109868000.0,"prev_closing_price":109165000.0,"acc_trade_price":59726546304.62442,"signed_change_price":703000.0,
            "signed_change_rate":0.006439793,"trade_volume":9.101e-05,"acc_trade_volume":544.24861805,"trade_timestamp":1787729040682,
            "market_state":"ACTIVE","stream_type":"REALTIME"}"""
        val frame = assertIs<UpbitWsMessage.Ticker>(UpbitTickerProtocol.parse(mapper, text)).frame
        assertEquals("KRW-BTC", frame.code)
        assertEquals(0, BigDecimal("109868000").compareTo(frame.tradePrice))
        assertEquals(0, BigDecimal("0.00009101").compareTo(frame.tradeVolume))
        assertEquals(BigDecimal("544.24861805"), frame.accTradeVolume)
        assertEquals(Instant.ofEpochMilli(1787729040682), frame.tradeTimestamp)
        assertEquals(UpbitWsMessage.Other, UpbitTickerProtocol.parse(mapper, """{"status":"UP"}"""))
        assertEquals(UpbitWsMessage.Error("TOO_MANY_REQUEST"),
            UpbitTickerProtocol.parse(mapper, """{"error":{"name":"TOO_MANY_REQUEST","message":"x"}}"""))
    }

    @Test
    fun `the subscribe request is ticket, ticker codes and the default format`() {
        assertEquals("""[{"ticket":"t"},{"type":"ticker","codes":["KRW-BTC","KRW-ETH"]},{"format":"DEFAULT"}]""",
            UpbitTickerProtocol.request(mapper, "t", listOf("KRW-BTC", "KRW-ETH")))
    }
}
