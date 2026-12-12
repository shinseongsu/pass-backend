package com.pass.broker.bithumb

import com.pass.broker.bithumb.application.CoinOrderBook
import com.pass.broker.bithumb.application.CoinTicker
import com.pass.broker.bithumb.application.BithumbMarketData
import com.pass.broker.bithumb.application.BithumbQuoteFailure
import com.pass.broker.bithumb.application.BithumbQuoteService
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

class BithumbQuoteServiceTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val asked = mutableListOf<String>()
    private val data = object : BithumbMarketData {
        override fun ticker(symbol: String): CoinTicker {
            asked += symbol
            return CoinTicker(symbol, BigDecimal("148601000"), BigDecimal("148737000"), BigDecimal("148737000"), BigDecimal("149360000"),
                BigDecimal("148288000"), BigDecimal("212.38911576"))
        }

        override fun orderBook(symbol: String): CoinOrderBook {
            asked += "$symbol/book"
            val rows = (1..30).map { BigDecimal(148_000_000 + it) to BigDecimal("1E-8") }
            return CoinOrderBook(symbol, rows, rows, Instant.parse("2026-12-11T00:59:59.762Z"))
        }
    }
    private val service = BithumbQuoteService(data, Clock.fixed(Instant.parse("2026-12-11T01:00:00Z"), ZoneOffset.UTC))

    private fun fields(json: String) = mapper.readTree(json).properties().map { it.key }.toSet()

    @Test
    fun `answers in the shared shapes with CRYPTO and the pair code`() {
        val quote = service.quote("CRYPTO", "krw-btc")
        assertEquals(listOf("KRW-BTC"), asked)
        val expected = ContractExamples.internal("broker-upbit-server", "quote").replace("upbit-public", "bithumb-public").replace("\"UPBIT\"", "\"BITHUMB\"")
        assertEquals(mapper.readTree(expected), mapper.readTree(mapper.writeValueAsString(quote)))
        assertEquals(fields(ContractExamples.internal("broker-kis-server", "quote")), fields(mapper.writeValueAsString(quote)))
        val book = service.orderBook("CRYPTO", "KRW-BTC")
        assertEquals("KRW-BTC/book", asked.last())
        assertEquals(15, book.asks.size)
        assertEquals("0.00000001", book.bids.first().quantity)
        assertEquals(fields(ContractExamples.internal("broker-upbit-server", "orderbook")), fields(mapper.writeValueAsString(book)))
    }

    @Test
    fun `stock markets and malformed pairs are refused before Bithumb`() {
        listOf("DOMESTIC" to "005930", "CRYPTO" to "BTC-ETH", "CRYPTO" to "../x", "crypto" to "KRW-BTC").forEach { (market, symbol) ->
            assertEquals(BrokerErrorCode.INVALID_SYMBOL, assertThrows<BithumbQuoteFailure> { service.quote(market, symbol) }.code)
            assertEquals(BrokerErrorCode.INVALID_SYMBOL, assertThrows<BithumbQuoteFailure> { service.orderBook(market, symbol) }.code)
        }
        assertEquals(emptyList(), asked)
    }
}
