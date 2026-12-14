package com.pass.broker.kis

import com.pass.broker.kis.application.AccountBindings
import com.pass.broker.kis.application.AccountListService
import com.pass.broker.kis.application.BalanceQueryService
import com.pass.broker.kis.application.QuoteQueryService
import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.BrokerGateway
import com.pass.broker.kis.domain.AccountBinding
import com.pass.broker.kis.infrastructure.kis.KisBalanceMapper
import com.pass.broker.kis.application.BrokerLog
import com.pass.broker.kis.presentation.BrokerQueryController
import com.pass.client.kis.KisBalancePages
import com.pass.contracts.ContractExamples
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// Sending side of the broker contract: real output must have exactly the fields of the shared examples (01-공통-인프라.md 3.5).
class BrokerContractProducerTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val id = "01936f5e-0000-7000-8000-000000000001"
    private val bindings = object : AccountBindings {
        override fun all() = listOf(
            AccountBinding(id, InvestEnvironment.KR_DEMO, Market.DOMESTIC, Currency.KRW, true),
            AccountBinding(id, InvestEnvironment.US_DEMO, Market.OVERSEAS, Currency.USD, true),
        )
    }
    private var reject = false
    private val gateway = object : BrokerGateway {
        override val broker = Broker.KIS
        override fun balance(binding: AccountBinding) = if (reject) throw BrokerFailure(BrokerErrorCode.BROKER_REJECTED, "x", "APBK0000")
        else KisBalanceMapper.snapshot(KisBalancePages(binding.environment, listOf(mapper.readTree(
            """{"output1":[{"pdno":"900001","prdt_name":"n","hldg_qty":"2","ord_psbl_qty":"1","pchs_avg_pric":"100","pchs_amt":"200","prpr":"110","evlu_amt":"220","evlu_pfls_amt":"20","evlu_pfls_rt":"10","fltt_rt":"-1"}],"output2":[{"dnca_tot_amt":"500"}]}"""))))
        override fun quote(environment: InvestEnvironment, exchange: String?, symbol: String) = com.pass.contracts.internal.broker.BrokerQuote(
            environment.id, Broker.KIS, "DOMESTIC", null, symbol, Currency.KRW, java.math.BigDecimal("71200"), java.math.BigDecimal("71500"),
            java.math.BigDecimal("71400"), java.math.BigDecimal("71800"), java.math.BigDecimal("71000"), java.math.BigDecimal("123"),
            java.time.Instant.parse("2026-12-09T01:00:00Z"))
    }
    private val mvc = MockMvcBuilders.standaloneSetup(BrokerQueryController(AccountListService(gateway, bindings),
        BalanceQueryService(gateway, bindings, BrokerLog()),
        QuoteQueryService(gateway, BrokerLog()), com.pass.broker.kis.application.BarQueryService(gateway, BrokerLog()))).build()

    private fun fields(node: JsonNode, prefix: String = ""): Set<String> = node.properties().flatMap { (key, value) ->
        val path = "$prefix$key"
        when {
            value.isObject -> fields(value, "$path.")
            value.isArray && value.size() > 0 && value.get(0).isObject -> fields(value.get(0), "$path[].")
            else -> setOf(path)
        }
    }.toSet()
    private fun example(name: String) = mapper.readTree(ContractExamples.internal("broker-kis-server", name))
    private fun call(path: String) = mvc.perform(get(path)).andReturn().response

    @Test
    fun `accounts and balance match the shared examples field for field`() {
        assertEquals(fields(example("accounts")), fields(mapper.readTree(call("/internal/v1/broker/accounts").contentAsString)))
        val balance = call("/internal/v1/broker/accounts/$id/balance?environment=kr-demo")
        assertEquals(200, balance.status)
        assertEquals(fields(example("balance")), fields(mapper.readTree(balance.contentAsString)))
    }

    @Test
    fun `quote matches the shared example field for field`() {
        val response = call("/internal/v1/broker/quotes/DOMESTIC/005930")
        assertEquals(200, response.status)
        assertEquals(example("quote"), mapper.readTree(response.contentAsString))
    }

    @Test
    fun `failures use the shared problem format and status`() {
        reject = true
        val response = call("/internal/v1/broker/accounts/$id/balance?environment=kr-demo")
        assertEquals(502, response.status)
        assertEquals("application/problem+json", response.contentType)
        assertEquals(fields(example("balance-problem")), fields(mapper.readTree(response.contentAsString)))
    }
}
