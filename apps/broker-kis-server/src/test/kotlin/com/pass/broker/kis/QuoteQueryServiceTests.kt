package com.pass.broker.kis

import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.BrokerGateway
import com.pass.broker.kis.application.QuoteQueryService
import com.pass.broker.kis.domain.AccountBinding
import com.pass.broker.kis.application.BrokerLog
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows

class QuoteQueryServiceTests {
    private val asked = mutableListOf<Triple<InvestEnvironment, String?, String>>()
    private val service = QuoteQueryService(object : BrokerGateway {
        override val broker = Broker.KIS
        override fun balance(binding: AccountBinding): Nothing = error("unused")
        override fun quote(environment: InvestEnvironment, exchange: String?, symbol: String): BrokerQuote {
            asked += Triple(environment, exchange, symbol)
            return BrokerQuote(environment.id, Broker.KIS, "DOMESTIC", exchange, symbol, Currency.KRW, BigDecimal("100"),
                null, null, null, null, null, Instant.EPOCH)
        }
    }, BrokerLog())

    @Test
    fun `markets map to paper environments only`() {
        service.quote("DOMESTIC", "005930", "NAS")
        service.quote("OVERSEAS", "aapl", "NAS")
        service.quote("DOMESTIC", "Q500001", null)
        assertEquals(listOf(
            Triple(InvestEnvironment.KR_DEMO, null, "005930"),
            Triple(InvestEnvironment.US_DEMO, "NAS", "AAPL"),
            Triple(InvestEnvironment.KR_DEMO, null, "Q500001"),
        ), asked)
    }

    @Test
    fun `bad markets, symbols and exchanges are refused before KIS is called`() {
        val cases = listOf(Triple("LIVE", "005930", null) to BrokerErrorCode.INVALID_ENVIRONMENT,
            Triple("DOMESTIC", "5930", null) to BrokerErrorCode.INVALID_SYMBOL,
            Triple("DOMESTIC", "../x", null) to BrokerErrorCode.INVALID_SYMBOL,
            Triple("OVERSEAS", "AAPL", null) to BrokerErrorCode.INVALID_SYMBOL,
            Triple("OVERSEAS", "AAPL", "TSE") to BrokerErrorCode.INVALID_SYMBOL)
        for ((input, code) in cases) {
            assertEquals(code, assertThrows<BrokerFailure> { service.quote(input.first, input.second, input.third) }.code)
        }
        assertEquals(0, asked.size)
    }
}
