package com.pass.market

import com.pass.contracts.ContractExamples
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.SymbolKey
import com.pass.market.infrastructure.broker.BrokerSubscriptionClient
import com.pass.support.internalapi.InternalClient
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import tools.jackson.databind.json.JsonMapper

/**
 * Receiving side of the subscription contract (아키텍처 R-10, 01 3.5): the request market sends equals the shared request
 * example, and the shared response example reads into the feed status market uses.
 */
class BrokerSubscriptionContractTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private var sent: Any? = null
    private val client = object : InternalClient {
        override val target = "broker-kis-server"
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T = answer(type)
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = error("unused")
        override fun <T : Any> put(path: String, body: Any, type: Class<T>): T {
            sent = body
            return answer(type)
        }
        private fun <T : Any> answer(type: Class<T>) = mapper.readValue(ContractExamples.internal("broker-kis-server", "subscriptions"), type)
    }
    private val samsung = Feed(SymbolKey.of("DOMESTIC", "005930")!!, Channel.QUOTE)
    private val apple = Feed(SymbolKey.of("OVERSEAS", "NAS.AAPL")!!, Channel.QUOTE)

    @Test
    fun `the request equals the shared example and the shared answer becomes the feed status`() {
        val status = BrokerSubscriptionClient(client).replace(listOf(samsung, apple))
        assertEquals(mapper.readTree(ContractExamples.internal("broker-kis-server", "subscriptions-request")), mapper.valueToTree(sent))
        assertEquals(mapOf(samsung to "ACTIVE", apple to "POLLING"), status.items)
        assertEquals(true, status.connected)
        assertEquals(Instant.parse("2026-12-09T01:00:00Z"), status.lastFrameAt)
        assertEquals(40, status.limit)
        assertEquals(1, status.used)
    }
}
