package com.pass.broker.toss

import com.pass.broker.toss.application.TossLastPrice
import com.pass.broker.toss.application.TossQuoteFailure
import com.pass.broker.toss.application.TossQuoteService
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

class TossQuoteServiceTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val asked = mutableListOf<List<String>>()
    private val service = TossQuoteService({ symbols -> asked += symbols
        symbols.mapNotNull { if (it == "ZZZZ") null else TossLastPrice(it, BigDecimal(if (it == "AAPL") "185.70" else "72000"), if (it == "AAPL") "USD" else "KRW", null) }
    }, Clock.fixed(Instant.parse("2026-12-09T01:00:00Z"), ZoneOffset.UTC))

    private fun fields(json: String) = mapper.readTree(json).properties().map { it.key }.toSet()

    @Test
    fun `answers in the shared broker quote shape, overseas keeps the asked exchange`() {
        val quote = service.quote("OVERSEAS", "aapl", "NAS")
        assertEquals(listOf(listOf("AAPL")), asked)
        assertEquals("NAS", quote.exchange)
        assertEquals(BigDecimal("185.70"), quote.price)
        assertEquals(null, quote.prevClose)
        assertEquals(fields(ContractExamples.internal("broker-kis-server", "quote")), fields(mapper.writeValueAsString(quote)))
    }

    @Test
    fun `unknown or malformed symbols and a wrong currency are refused`() {
        assertEquals(BrokerErrorCode.INVALID_SYMBOL, assertThrows<TossQuoteFailure> { service.quote("OVERSEAS", "ZZZZ", "NAS") }.code)
        assertEquals(BrokerErrorCode.INVALID_SYMBOL, assertThrows<TossQuoteFailure> { service.quote("OVERSEAS", "AAPL", "TSE") }.code)
        assertEquals(BrokerErrorCode.INVALID_SYMBOL, assertThrows<TossQuoteFailure> { service.quote("DOMESTIC", "../x", null) }.code)
    }
}
