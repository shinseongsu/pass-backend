package com.pass.trade

import com.pass.contracts.ContractExamples
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import com.pass.trade.domain.TradeOrder
import com.pass.trade.infrastructure.broker.VirtualBrokerClient
import com.pass.trade.infrastructure.instrument.InstrumentTypeClient
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import tools.jackson.databind.json.JsonMapper

/**
 * trade → broker-virtual order request (01 3.5): what trade sends equals the shared example, with the instrument type it
 * read from instrument's order rules (B5). A failed or odd type lookup is null, never an error.
 */
class BrokerContractTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()

    private class Fake(override val target: String, private val answer: (String) -> Any) : InternalClient {
        var sent: Any? = null
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T =
            mapper().readValue(mapper().writeValueAsString(answer(path)), type)
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T {
            sent = body
            return mapper().readValue(ContractExamples.internal("broker-virtual-server", "order-result"), type)
        }
        private fun mapper() = JsonMapper.builder().findAndAddModules().build()
    }

    @Test
    fun `the order request carries the instrument type and equals the shared example`() {
        val broker = Fake("broker-virtual-server") { error("unused") }
        val order = TradeOrder("01a2a0e1-0000-7000-8000-000000000001", "01a2a0e1-0000-7000-8000-0000000000c1", "hash",
            "01a2a0e0-0000-7000-8000-0000000000b1", "01a2a0e0-0000-7000-8000-00000000a001", "kr-virtual", Market.DOMESTIC, "005930",
            "KRX", Side.BUY, OrderType.LIMIT, BigDecimal("10"), BigDecimal("70000"), "KRW", "manual", null, null, "STOCK")
        VirtualBrokerClient(broker).place(order, 1)
        assertEquals(mapper.readTree(ContractExamples.internal("broker-virtual-server", "order-request")), mapper.valueToTree(broker.sent))
    }

    @Test
    fun `the type comes from the order rules, and any trouble leaves it unknown`() {
        val rules = mapper.readTree(ContractExamples.internal("instrument-server", "order-rules"))
        val known = InstrumentTypeClient(Fake("instrument-server") { rules })
        assertEquals(rules.get("type").asString(), known.typeOf("KRX", "005930"))
        val odd = (rules.deepCopy() as tools.jackson.databind.node.ObjectNode).put("type", "etf;drop")
        assertNull(InstrumentTypeClient(Fake("instrument-server") { odd }).typeOf("KRX", "069500"))
        val down = InstrumentTypeClient(Fake("instrument-server") {
            throw InternalCallFailure(InternalFailureKind.NOT_SENT, "instrument-server", null, null)
        })
        assertNull(down.typeOf("KRX", "069500"))
    }
}
