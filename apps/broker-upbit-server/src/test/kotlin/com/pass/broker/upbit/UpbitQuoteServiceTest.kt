package com.pass.broker.upbit

import com.pass.broker.upbit.application.CoinOrderBook
import com.pass.broker.upbit.application.CoinPair
import com.pass.broker.upbit.application.CoinTick
import com.pass.broker.upbit.application.UpbitRealtimeService
import com.pass.contracts.event.BrokerQuotePayload
import com.pass.broker.upbit.application.CoinTicker
import com.pass.broker.upbit.application.UpbitMarketData
import com.pass.broker.upbit.application.UpbitQuoteFailure
import com.pass.broker.upbit.application.UpbitQuoteService
import com.pass.contracts.ContractExamples
import com.pass.contracts.internal.broker.BrokerErrorCode
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

class UpbitQuoteServiceTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val asked = mutableListOf<String>()
    private val data = object : UpbitMarketData {
        override fun ticker(symbol: String): CoinTicker {
            asked += symbol
            return CoinTicker(symbol, BigDecimal("148601000"), BigDecimal("148737000"), BigDecimal("148737000"), BigDecimal("149360000"),
                BigDecimal("148288000"), BigDecimal("212.38911576"))
        }

        override fun orderBook(symbol: String, levels: Int): CoinOrderBook {
            asked += "$symbol/$levels"
            val rows = (1..30).map { BigDecimal(148_000_000 + it) to BigDecimal("1E-8") }
            return CoinOrderBook(symbol, rows, rows, Instant.parse("2026-12-11T00:59:59.762Z"))
        }

        override fun krwPairs(): List<CoinPair> {
            asked += "pairs"
            return listOf(CoinPair("KRW-BTC", "비트코인", "Bitcoin", false, emptyList()),
                CoinPair("KRW-ETH", "이더리움", "Ethereum", true, listOf("PRICE_FLUCTUATIONS")))
        }
    }
    private val service = UpbitQuoteService(data, Clock.fixed(Instant.parse("2026-12-11T01:00:00Z"), ZoneOffset.UTC))

    private fun fields(json: String) = mapper.readTree(json).properties().map { it.key }.toSet()

    @Test
    fun `answers in the shared shapes with CRYPTO and the pair code`() {
        val quote = service.quote("CRYPTO", "krw-btc")
        assertEquals(listOf("KRW-BTC"), asked)
        assertEquals(mapper.readTree(ContractExamples.internal("broker-upbit-server", "quote")), mapper.readTree(mapper.writeValueAsString(quote)))
        assertEquals(fields(ContractExamples.internal("broker-kis-server", "quote")), fields(mapper.writeValueAsString(quote)))
        val book = service.orderBook("CRYPTO", "KRW-BTC")
        assertEquals("KRW-BTC/15", asked.last())
        assertEquals(15, book.asks.size)
        assertEquals("0.00000001", book.bids.first().quantity)
        assertEquals(fields(ContractExamples.internal("broker-upbit-server", "orderbook")), fields(mapper.writeValueAsString(book)))
    }

    @Test
    fun `stock markets and malformed pairs are refused before Upbit`() {
        listOf("DOMESTIC" to "005930", "CRYPTO" to "BTC-ETH", "CRYPTO" to "../x", "crypto" to "KRW-BTC").forEach { (market, symbol) ->
            assertEquals(BrokerErrorCode.INVALID_SYMBOL, assertThrows<UpbitQuoteFailure> { service.quote(market, symbol) }.code)
            assertEquals(BrokerErrorCode.INVALID_SYMBOL, assertThrows<UpbitQuoteFailure> { service.orderBook(market, symbol) }.code)
        }
        assertEquals(emptyList(), asked)
    }

    @Test
    fun `19-d the pair list goes to instrument in the contracts shape`() {
        val list = service.markets("CRYPTO")
        assertEquals(listOf("KRW-BTC", "KRW-ETH"), list.markets.map { it.symbol })
        assertEquals(listOf("PRICE_FLUCTUATIONS"), list.markets[1].cautions)
        assertThrows<UpbitQuoteFailure> { service.markets("DOMESTIC") }
    }

    @Test
    fun `19-d realtime subscribes every KRW pair and sends the latest tick per pair, change rate in percent`() {
        val subscribed = mutableListOf<List<String>>()
        val sent = mutableListOf<BrokerQuotePayload>()
        val realtime = UpbitRealtimeService(data, { subscribed += it }, { sent += it }, 300,
            Clock.fixed(Instant.parse("2026-12-11T01:00:00Z"), ZoneOffset.UTC))
        realtime.refreshCodes()
        assertEquals(listOf(listOf("KRW-BTC", "KRW-ETH")), subscribed)
        fun tick(price: String, ms: Long) = CoinTick("KRW-BTC", BigDecimal(price), BigDecimal("703000"), BigDecimal("0.006439793"), null, null,
            null, BigDecimal("0.0001"), BigDecimal("544.24861805"), null, Instant.ofEpochMilli(ms))
        realtime.onTick(tick("109868000", 2_000))
        realtime.onTick(tick("109867000", 1_000)) // older: dropped
        realtime.flush()
        realtime.flush()
        val payload = sent.single()
        assertEquals("CRYPTO", payload.market)
        assertEquals("UPBIT", payload.broker)
        assertEquals(BigDecimal("109868000"), payload.price)
        assertEquals(0, BigDecimal("0.6439793").compareTo(payload.changeRate))
    }
}
