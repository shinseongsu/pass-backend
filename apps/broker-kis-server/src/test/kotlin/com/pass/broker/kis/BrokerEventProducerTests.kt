package com.pass.broker.kis

import com.pass.broker.kis.infrastructure.events.KafkaBrokerEvents
import com.pass.contracts.ContractExamples
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.BrokerQuotePayload
import com.pass.contracts.event.PriceLevel
import com.pass.support.kafka.EventPublisher
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.CompletableFuture
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.core.ProducerFactory
import org.springframework.kafka.support.SendResult
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

// Sending side of the event contract (01 3.5): what broker-kis puts on Kafka has exactly the example's fields.
class BrokerEventProducerTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val sent = mutableListOf<Triple<String, String, String>>()
    private val kafka = object : KafkaTemplate<String, String>(ProducerFactory<String, String> { error("unused") }) {
        override fun send(topic: String, key: String, data: String?): CompletableFuture<SendResult<String, String>> {
            sent += Triple(topic, key, data!!)
            return CompletableFuture()
        }
    }
    private val events = KafkaBrokerEvents(EventPublisher(kafka, mapper, "broker-kis-server"))

    private fun fields(node: JsonNode, prefix: String = ""): Set<String> = node.properties().flatMap { (key, value) ->
        if (value.isObject) fields(value, "$prefix$key.") else setOf("$prefix$key")
    }.toSet()

    private fun assertSameFields(eventType: String, topic: String, key: String) {
        val (sentTopic, sentKey, json) = sent.removeFirst()
        assertEquals(topic, sentTopic)
        assertEquals(key, sentKey)
        assertEquals(fields(mapper.readTree(ContractExamples.event(eventType, 1))), fields(mapper.readTree(json)))
        assertEquals(eventType, mapper.readTree(json)["eventType"].asString())
    }

    @Test
    fun `trade, order book and health match the shared examples`() {
        val now = Instant.parse("2026-12-09T00:33:54Z")
        events.quote("kr-demo", BrokerQuotePayload("KIS", "DOMESTIC", "KRX", "005930", "STREAM", "PAPER", BigDecimal("71900"),
            BigDecimal("-100"), BigDecimal("-0.14"), BigDecimal.ONE, BigDecimal("3052507"), null, null, now, now, false, 1,
            BigDecimal("72100"), BigDecimal("72400"), BigDecimal("71700"), BigDecimal("219853241700")))
        assertSameFields("broker.quote.trade", "broker.quote", "DOMESTIC:005930")
        events.quote("kr-demo", BrokerQuotePayload("KIS", "DOMESTIC", "KRX", "005930", "STREAM", "PAPER", null, null, null, null, null,
            listOf(PriceLevel(BigDecimal("72000"), BigDecimal("1200"))), listOf(PriceLevel(BigDecimal("71900"), BigDecimal("800"))), now, now, false, 2))
        assertSameFields("broker.quote.orderbook", "broker.quote", "DOMESTIC:005930")
        events.health("kr-demo", 7, BrokerHealthPayload("KIS", "kr-demo", "WS_QUOTE", "UP", null, 0, null, now, null, "FAKE"))
        assertSameFields("broker.health.changed", "broker.health", "KIS:kr-demo:WS_QUOTE")
        events.quote("us-demo", BrokerQuotePayload("KIS", "OVERSEAS", "NAS", "AAPL", "POLLING", "PAPER", BigDecimal.TEN, null, null, null,
            null, null, null, now, now, false, 3))
        assertEquals("OVERSEAS:NAS.AAPL", sent.single().second)
    }
}
