package com.pass.broker.virtual.presentation

import com.pass.broker.virtual.application.VirtualSettings
import com.pass.broker.virtual.domain.FeeSchedule
import com.pass.contracts.ContractExamples
import com.pass.core.Market
import java.math.BigDecimal
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import org.mockito.Mockito.mock
import tools.jackson.databind.json.JsonMapper

/** 01 3.5 계약 (아키텍처 D-7 ④): the `terms` broker-virtual sends with application.yaml's 임시값 equals the shared example. */
class TermsContractTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()

    @Test
    fun `terms with the yaml values match the example account-server reads`() {
        val zero = FeeSchedule(BigDecimal.ZERO, BigDecimal.ZERO)
        val coin = FeeSchedule(BigDecimal("0.0005"), BigDecimal.ZERO, 8)
        val stock = FeeSchedule(BigDecimal("0.000140527"), BigDecimal("0.002"))
        val etf = FeeSchedule(BigDecimal("0.000140527"), BigDecimal.ZERO)
        // B5: `fees` = each market's default type, `feesByType` = every row.
        val fees = mapOf(Market.DOMESTIC to mapOf("STOCK" to stock, "ETF" to etf), Market.OVERSEAS to mapOf("STOCK" to zero),
            Market.CRYPTO to mapOf("CRYPTO" to coin))
        val settings = VirtualSettings(true, mapOf(Market.DOMESTIC to BigDecimal("10000000"), Market.OVERSEAS to BigDecimal("10000"),
            Market.CRYPTO to BigDecimal("10000000")), fees,
            "IMMEDIATE", BigDecimal("0.05"), Duration.ofSeconds(10), true, minOrderAmount = mapOf(Market.CRYPTO to BigDecimal("5000")))
        val controller = BrokerVirtualController(mock(), mock(), mock(), settings, mock(), mock())

        val sent = mapper.readTree(mapper.writeValueAsString(controller.terms()))

        assertEquals(mapper.readTree(ContractExamples.internal("broker-virtual-server", "terms")), sent)
    }
}
