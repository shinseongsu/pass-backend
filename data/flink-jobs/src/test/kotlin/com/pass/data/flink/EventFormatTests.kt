package com.pass.data.flink

import com.pass.contracts.ContractExamples
import com.pass.contracts.event.DataAlertPayload
import com.pass.contracts.event.EventTypes
import com.pass.data.flink.domain.AlertBook
import com.pass.data.flink.domain.AlertState
import com.pass.data.flink.domain.AlertSubject
import com.pass.data.flink.domain.AlertType
import com.pass.data.flink.domain.Observed
import com.pass.data.flink.infrastructure.AlertOutput
import com.pass.data.flink.infrastructure.EventParser
import com.pass.data.flink.infrastructure.Rows
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule

/** The jobs read and write the formats of libs/contracts (08 12장 계약): the registered examples are the reference. */
class EventFormatTests {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()

    @Test
    fun `quotes, order events and fills of the contract examples are read`() {
        val quote = assertNotNull(EventParser.quote(ContractExamples.event("market.quote.updated", 1), 7))
        assertEquals(listOf("DOMESTIC", "005930", "KIS", "KIS_WS", "OWNER_ONLY"), listOf(quote.market, quote.symbol, quote.broker, quote.source, quote.visibility))
        assertEquals(BigDecimal("71900"), quote.price)
        assertEquals(Instant.parse("2026-12-09T00:33:54Z").toEpochMilli(), quote.tradedAt)

        val order = assertNotNull(EventParser.order(ContractExamples.event("trade.order.filled", 1)))
        assertEquals(listOf("FILLED", "VIRTUAL", "manual", "01a2a0e1-0000-7000-8000-000000000001:1"),
            listOf(order.status, order.broker, order.source, order.lastFillNo))
        assertEquals(4, order.version)

        val fill = assertNotNull(EventParser.fill(ContractExamples.event("broker.execution.fill", 1)))
        assertEquals(listOf("01a2a0e1-0000-7000-8000-000000000001:1", "BUY", "KRW"), listOf(fill.executionNo, fill.side, fill.currency))
        assertEquals(BigDecimal("10") to BigDecimal("70000"), fill.quantity to fill.price)
    }

    @Test
    fun `other event types on the same topic and broken records are skipped`() {
        assertNull(EventParser.fill(ContractExamples.event("trade.order.filled", 1)))
        assertNull(EventParser.quote("not json", 0))
        assertNull(EventParser.order("""{"eventType":"trade.order.filled","payload":{}}"""))
    }

    @Test
    fun `delays come from source ts_ms for CDC and occurredAt for outbox topics`() {
        val cdc = """{"schema":{},"payload":{"op":"u","source":{"ts_ms":1000},"after":{}}}"""
        assertEquals(1_500L, EventParser.delay("cdc.trade.orders", cdc, 2_500)?.millis)
        assertEquals("connect-analytics", EventParser.delay("cdc.trade.orders", cdc, 2_500)?.pipeline)
        val outbox = EventParser.delay("broker.execution", ContractExamples.event("broker.execution.fill", 1),
            Instant.parse("2026-12-09T01:00:01.323456Z").toEpochMilli())
        assertEquals("outbox" to 200L, outbox?.pipeline to outbox?.millis)
    }

    @Test
    fun `a fill row has the exact amount and the market's trading day`() {
        val fill = EventParser.fill(ContractExamples.event("broker.execution.fill", 1))!!
            .copy(quantity = BigDecimal("0.12345678"), price = BigDecimal("123456.12345678"))
        val row = mapper.readTree(Rows.fill(fill))
        assertEquals("15241.4954732565279684", row["amount"].asString())
        assertEquals("2026-12-09", row["trading_date"].asString())
    }

    @Test
    fun `data alert envelopes are registered events with the example's fields`() {
        val alert = AlertBook(AlertType.BROKER_QUALITY_DROP, "flink:broker-quality").fire(AlertState(), "BROKER_QUALITY_DROP:VIRTUAL",
            AlertSubject(broker = "VIRTUAL"), Observed("1.00", "0.2", "RATIO", 0, 60_000), "실패 급증", 1_765_681_260_123)!!
        val sent = mapper.readTree(AlertOutput.envelope(alert))
        val type = assertNotNull(EventTypes.find(sent["eventType"].asString(), sent["schemaVersion"].asInt()))
        assertEquals("data.alert", type.topic)
        val payload = mapper.treeToValue(sent["payload"], DataAlertPayload::class.java)
        assertEquals(listOf("BROKER_QUALITY_DROP", "CRITICAL", "FIRING", "VIRTUAL"), listOf(payload.alertType, payload.severity, payload.state, payload.subject.broker))
        assertEquals(1_765_681_260_123, sent["aggregateVersion"].asLong())
        assertEquals(names(mapper.readTree(ContractExamples.event("data.alert.fired", 1))), names(sent))
        assertEquals(AlertOutput.envelope(alert), AlertOutput.envelope(alert), "a resend is the same event (same eventId)")
    }

    private fun names(node: JsonNode, prefix: String = ""): Set<String> = node.propertyNames().flatMap { name ->
        val child = node[name]
        setOf("$prefix$name") + if (child.isObject) names(child, "$prefix$name.") else emptySet()
    }.toSet()
}
