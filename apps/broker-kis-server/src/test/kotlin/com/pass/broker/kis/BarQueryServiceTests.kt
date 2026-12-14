package com.pass.broker.kis

import com.pass.broker.kis.application.BarQueryService
import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.BrokerGateway
import com.pass.broker.kis.application.BrokerLog
import com.pass.broker.kis.domain.AccountBinding
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.PriceBar
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows

class BarQueryServiceTests {
    private val asked = mutableListOf<List<Any?>>()
    private val service = BarQueryService(object : BrokerGateway {
        override val broker = Broker.KIS
        override fun balance(binding: AccountBinding): Nothing = error("unused")
        override fun quote(environment: InvestEnvironment, exchange: String?, symbol: String): Nothing = error("unused")
        override fun dailyBars(environment: InvestEnvironment, exchange: String?, symbol: String, from: LocalDate, to: LocalDate): List<PriceBar> {
            asked += listOf(environment, exchange, symbol, from, to)
            return listOf(PriceBar(Instant.EPOCH, from, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE))
        }
    }, BrokerLog())

    @Test
    fun `daily bars go to the paper environment of the market`() {
        val domestic = service.bars("DOMESTIC", "005930", null, "1d", "2026-01-02", "2026-12-11")
        val overseas = service.bars("OVERSEAS", "aapl", "NAS", "1d", "2026-12-01", "2026-12-11")
        assertEquals(Currency.KRW to Currency.USD, domestic.currency to overseas.currency)
        assertEquals(listOf(InvestEnvironment.KR_DEMO, null, "005930", LocalDate.of(2026, 1, 2), LocalDate.of(2026, 12, 11)), asked[0])
        assertEquals(listOf(InvestEnvironment.US_DEMO, "NAS", "AAPL"), asked[1].take(3))
    }

    @Test
    fun `minute bars, bad ranges and bad symbols are refused before KIS is called`() {
        val cases = listOf(
            listOf("DOMESTIC", "005930", null, "1m", "2026-12-01", "2026-12-11") to BrokerErrorCode.INTERVAL_NOT_SUPPORTED,
            listOf("DOMESTIC", "005930", null, "1d", "2026-12-11", "2026-12-01") to BrokerErrorCode.INVALID_RANGE,
            listOf("DOMESTIC", "005930", null, "1d", "2025-01-01", "2026-12-11") to BrokerErrorCode.INVALID_RANGE,
            listOf("DOMESTIC", "005930", null, "1d", "12/01", "2026-12-11") to BrokerErrorCode.INVALID_RANGE,
            listOf("OVERSEAS", "AAPL", "TSE", "1d", "2026-12-01", "2026-12-11") to BrokerErrorCode.INVALID_SYMBOL,
            listOf("CRYPTO", "KRW-BTC", null, "1d", "2026-12-01", "2026-12-11") to BrokerErrorCode.INVALID_ENVIRONMENT,
        )
        for ((input, code) in cases) {
            val failure = assertThrows<BrokerFailure> {
                service.bars(input[0]!!, input[1]!!, input[2], input[3]!!, input[4]!!, input[5]!!)
            }
            assertEquals(code, failure.code, input.toString())
        }
        assertEquals(0, asked.size)
    }
}
