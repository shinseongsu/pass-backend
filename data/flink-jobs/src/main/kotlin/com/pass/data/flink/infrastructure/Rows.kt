package com.pass.data.flink.infrastructure

import com.pass.data.flink.domain.Fill
import com.pass.data.flink.domain.MinuteBar
import com.pass.data.flink.domain.MinuteCounts
import com.pass.data.flink.domain.OrderSteps
import com.pass.data.flink.domain.Percentiles
import com.pass.data.flink.domain.TradingDay
import java.time.Instant
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

/** JSON lines for the ClickHouse tables of data/clickhouse (column names there). Times as ISO-8601 UTC. */
object Rows {
    private val mapper = JsonMapper.builder().build()

    private fun row(fill: ObjectNode.() -> Unit): String = mapper.createObjectNode().apply(fill).toString()
    private fun iso(millis: Long): String = Instant.ofEpochMilli(millis).toString()
    private fun ObjectNode.time(name: String, millis: Long) { if (millis > 0) put(name, iso(millis)) else putNull(name) }

    fun bar(b: MinuteBar, version: Long) = row {
        put("market", b.market); put("symbol", b.symbol); put("bar_start", iso(b.start))
        put("open", b.open); put("high", b.high); put("low", b.low); put("close", b.close); put("volume", b.volume)
        put("tick_count", b.ticks); put("source", b.source); put("visibility", b.visibility); put("version", version)
    }

    fun fill(f: Fill) = row {
        put("trading_date", TradingDay.of(f.market, f.filledAt).toString()); put("order_id", f.orderId); put("execution_no", f.executionNo)
        put("account_id", f.accountId); put("broker", f.broker); put("market", f.market); put("exchange", f.exchange)
        put("symbol", f.symbol); put("side", f.side); put("currency", f.currency)
        put("quantity", f.quantity.toPlainString()); put("price", f.price.toPlainString())
        put("amount", f.quantity.multiply(f.price).toPlainString()); put("fee", f.fee.toPlainString()); put("tax", f.tax.toPlainString())
        put("filled_at", Instant.ofEpochMilli(f.filledAt).toString()); put("event_id", f.eventId); put("version", f.version)
    }

    fun order(s: OrderSteps) = row {
        put("trading_date", TradingDay.of(s.market, s.createdAt).toString()); put("order_id", s.orderId); put("broker", s.broker)
        put("market", s.market); put("source", s.source); put("status", s.status); put("reject_kind", s.rejectKind)
        time("created_at", s.createdAt); time("sent_at", s.sentAt); time("accepted_at", s.acceptedAt)
        time("first_fill_at", s.firstFillAt); time("closed_at", s.closedAt)
        s.acceptMillis?.let { put("accept_ms", it) } ?: putNull("accept_ms")
        put("ever_unknown", if (s.everUnknown) 1 else 0); put("version", s.version)
    }

    fun brokerMinute(broker: String, c: MinuteCounts, version: Long) = row {
        put("broker", broker); put("minute", iso(c.minute)); put("decided", c.decided); put("accepted", c.accepted)
        put("failed", c.failed); put("unknown", c.unknown); put("refused", c.refused); put("filled", c.filled)
        c.acceptP95()?.let { put("accept_ms_p95", it) } ?: putNull("accept_ms_p95"); put("version", version)
    }

    fun latency(pipeline: String, source: String, minute: Long, delays: List<Long>, version: Long) = row {
        put("pipeline", pipeline); put("source", source); put("minute", iso(minute)); put("events", delays.size)
        put("p50_ms", Percentiles.of(delays, 0.5) ?: 0.0); put("p95_ms", Percentiles.of(delays, 0.95) ?: 0.0)
        put("max_ms", (delays.maxOrNull() ?: 0L).toDouble()); put("version", version)
    }
}
