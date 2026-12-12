package com.pass.trade

import com.pass.contracts.ContractExamples
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.support.internalapi.InternalClient
import com.pass.trade.application.port.RiskAnswer
import com.pass.trade.domain.TradeOrder
import com.pass.trade.infrastructure.risk.RiskClient
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import tools.jackson.databind.json.JsonMapper

/**
 * trade ↔ risk check contract (아키텍처 E-3, 01 3.5): the request trade sends equals the shared request example, and the
 * shared answer example reads into a decision.
 */
class RiskContractTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private var sent: Any? = null
    private val risk = object : InternalClient {
        override val target = "risk-server"
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T = error("unused")
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T {
            sent = body
            return mapper.readValue(ContractExamples.internal("risk-server", "check-result"), type)
        }
    }

    @Test
    fun `the check request equals the shared example`() {
        val order = TradeOrder("01a2a0e1-0000-7000-8000-000000000001", "01a2a0e1-0000-7000-8000-0000000000c1", "hash",
            "01a2a0e0-0000-7000-8000-0000000000b1", "01a2a0e0-0000-7000-8000-00000000a001", "kr-virtual", Market.DOMESTIC, "005930",
            "KRX", Side.BUY, OrderType.LIMIT, BigDecimal("10"), BigDecimal("70000"), "KRW", "manual", null)
        val answer = RiskClient(risk).check(order)
        assertEquals(mapper.readTree(ContractExamples.internal("risk-server", "check-request")), mapper.valueToTree(sent))
        val expected = mapper.readTree(ContractExamples.internal("risk-server", "check-result"))
        assertEquals(expected.get("decision").asString() == "APPROVED", answer == RiskAnswer.Approved)
    }
}
