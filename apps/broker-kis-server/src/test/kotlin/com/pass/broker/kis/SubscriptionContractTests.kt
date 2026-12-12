package com.pass.broker.kis

import com.pass.broker.kis.application.BrokerEvents
import com.pass.broker.kis.application.RealtimeConnection
import com.pass.broker.kis.application.RealtimeHealth
import com.pass.broker.kis.application.RealtimeLog
import com.pass.broker.kis.application.RealtimeSink
import com.pass.broker.kis.application.RealtimeSubscriptionService
import com.pass.broker.kis.domain.RealtimeChannel
import com.pass.broker.kis.presentation.SubscriptionController
import com.pass.contracts.ContractExamples
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.BrokerQuotePayload
import java.time.Clock
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Sending side of the subscription contract (아키텍처 R-10, 01 3.5): the shared request example goes in through the real
 * controller and the answer has exactly the fields of the shared response example.
 */
class SubscriptionContractTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val connection = object : RealtimeConnection {
        override val connected = true
        override val lastFrameAt: Instant? = Instant.parse("2026-12-09T01:00:00Z")
        override var generation = 1L
        override val upstream = "FAKE"
        override fun attach(sink: RealtimeSink) {}
        override fun send(channel: RealtimeChannel, symbol: String, register: Boolean) = true
    }
    private val events = object : BrokerEvents {
        override fun quote(environment: String, payload: BrokerQuotePayload) {}
        override fun health(environment: String, version: Long, payload: BrokerHealthPayload) {}
    }
    private val service = RealtimeSubscriptionService(connection, events, RealtimeHealth(events, { "FAKE" }, Clock.systemUTC()), RealtimeLog(), 40)
    private val mvc = MockMvcBuilders.standaloneSetup(SubscriptionController(service)).build()

    private fun fields(node: JsonNode, prefix: String = ""): Set<String> = node.properties().flatMap { (key, value) ->
        val path = "$prefix$key"
        if (value.isArray && value.size() > 0 && value.get(0).isObject) fields(value.get(0), "$path[].") else setOf(path)
    }.toSet()

    @Test
    fun `the shared request example is accepted and the answer has the fields of the shared response example`() {
        val request = ContractExamples.internal("broker-kis-server", "subscriptions-request")
        val response = mvc.perform(put("/internal/v1/broker/subscriptions").contentType(MediaType.APPLICATION_JSON).content(request))
            .andReturn().response
        assertEquals(200, response.status)
        val actual = mapper.readTree(response.contentAsString)
        val expected = mapper.readTree(ContractExamples.internal("broker-kis-server", "subscriptions"))
        assertEquals(fields(expected), fields(actual))
        // Same items in the same order; the overseas one is polled (no paper WebSocket), as in the example.
        fun symbols(node: JsonNode) = (0 until node.get("items").size()).map { node.get("items").get(it).get("symbol").asString() }
        assertEquals(symbols(expected), symbols(actual))
        assertEquals("POLLING", actual.get("items").get(1).get("status").asString())
    }
}
