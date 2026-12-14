package com.pass.data.flink.infrastructure

import com.pass.data.flink.domain.Delay
import com.pass.data.flink.domain.Fill
import com.pass.data.flink.domain.OrderEvent
import com.pass.data.flink.domain.Quote
import java.math.BigDecimal
import java.time.Instant
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Reads the event envelope (_공통규칙.md 3장) into the job records. Returns null for a record that is not the expected
 * kind (another event type on the same topic) or cannot be read; the caller counts those, never logs their text.
 */
object EventParser {
    private val mapper = JsonMapper.builder().build()

    private fun tree(value: String?): JsonNode? =
        try { value?.let(mapper::readTree)?.takeIf { it.isObject } } catch (_: RuntimeException) { null }

    private fun JsonNode.text(name: String): String? = get(name)?.takeIf { it.isString }?.asString()?.takeIf { it.isNotEmpty() }
    private fun JsonNode.decimal(name: String): BigDecimal? = text(name)?.toBigDecimalOrNull() ?: get(name)?.takeIf { it.isNumber }?.decimalValue()
    private fun JsonNode.time(name: String): Long? = text(name)?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }

    fun quote(value: String?, receivedAt: Long): Quote? {
        val e = tree(value) ?: return null
        if (e.text("eventType") != "market.quote.updated") return null
        val p = e.get("payload") ?: return null
        return Quote(p.text("market") ?: return null, p.text("symbol") ?: return null, p.text("broker") ?: "", p.text("source") ?: "",
            p.text("visibility") ?: "OWNER_ONLY", p.decimal("price") ?: return null, p.decimal("tradeVolume") ?: BigDecimal.ZERO,
            p.time("tradedAt") ?: return null, receivedAt)
    }

    fun order(value: String?): OrderEvent? {
        val e = tree(value) ?: return null
        if (e.text("eventType")?.startsWith("trade.order.") != true) return null
        val p = e.get("payload") ?: return null
        return OrderEvent(p.text("orderId") ?: return null, e.get("aggregateVersion")?.asLong() ?: return null, p.text("broker") ?: "",
            p.text("market") ?: "", p.text("source") ?: "", p.text("status") ?: return null, p.text("fromStatus"), p.text("rejectKind"),
            p.get("lastFill")?.text("executionNo"), e.time("occurredAt") ?: return null)
    }

    fun fill(value: String?): Fill? {
        val e = tree(value) ?: return null
        if (e.text("eventType") != "broker.execution.fill") return null
        val p = e.get("payload") ?: return null
        return Fill(p.text("orderId") ?: return null, p.text("executionNo") ?: return null, e.get("aggregateVersion")?.asLong() ?: 0,
            p.text("accountId") ?: return null, p.text("broker") ?: "", p.text("market") ?: "", p.text("exchange") ?: "",
            p.text("symbol") ?: return null, p.text("side") ?: return null, p.text("currency") ?: "",
            p.decimal("fillQuantity") ?: return null, p.decimal("fillPrice") ?: return null, p.decimal("fee") ?: BigDecimal.ZERO,
            p.decimal("tax") ?: BigDecimal.ZERO, p.time("filledAt") ?: p.time("receivedAt") ?: return null, e.text("eventId") ?: "")
    }

    /**
     * Delivery delay (08 7.3 pipeline-latency): CDC records (`cdc.*`, Debezium JSON with or without its schema wrapper)
     * from `source.ts_ms`, outbox events from the envelope's `occurredAt` (written in the same transaction as the row).
     */
    fun delay(topic: String, value: String?, kafkaTime: Long): Delay? {
        val e = tree(value) ?: return null
        val cdc = topic.startsWith("cdc.")
        val changedAt = if (cdc) (e.get("payload") ?: e).get("source")?.get("ts_ms")?.takeIf { it.isNumber }?.asLong() else e.time("occurredAt")
        changedAt ?: return null
        return Delay(if (cdc) "connect-analytics" else "outbox", topic, kafkaTime, (kafkaTime - changedAt).coerceAtLeast(0))
    }
}
