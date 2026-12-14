package com.pass.data.flink.application

import com.pass.data.flink.domain.BurstRule
import com.pass.data.flink.domain.Fill
import com.pass.data.flink.domain.OrderEvent
import com.pass.data.flink.domain.Quote
import com.pass.data.flink.infrastructure.AlertOutput
import com.pass.data.flink.infrastructure.JobSettings
import com.pass.data.flink.infrastructure.KafkaInput
import org.apache.flink.api.common.eventtime.WatermarkStrategy
import org.apache.flink.api.common.functions.FilterFunction
import org.apache.flink.api.java.functions.KeySelector
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment

/**
 * anomaly (08 7.1·7.3): `market.quote`, `trade.order-event`, `broker.execution` → `data.alert` only.
 * QUOTE_STALE per market and quote source, QUOTE_JUMP per symbol, ORDER_UNKNOWN_BURST per broker, STRATEGY_ORDER_BURST
 * per strategy, EXECUTION_WITHOUT_ORDER per order. QUOTE_JUMP does not yet skip symbols with a split that day:
 * `corporate-action.applied` has no sender (08 7.3 메모).
 */
object AnomalyJob {
    const val NAME = "anomaly"

    fun build(env: StreamExecutionEnvironment, settings: JobSettings) {
        val quotes = env.fromSource(KafkaInput.source(settings, "$NAME-quote", listOf("market.quote")), WatermarkStrategy.noWatermarks(), "market.quote")
            .flatMap(ParseQuotes()).name("read quotes")
        val orders = env.fromSource(KafkaInput.source(settings, "$NAME-order", listOf("trade.order-event")), WatermarkStrategy.noWatermarks(),
            "trade.order-event").flatMap(ParseOrders()).name("read order events")
        val fills = env.fromSource(KafkaInput.source(settings, "$NAME-fill", listOf("broker.execution")), WatermarkStrategy.noWatermarks(),
            "broker.execution").flatMap(ParseFills()).name("read fills")

        val stale = quotes.keyBy(FeedKey()).process(QuoteStaleFunction(NAME)).name("quote stale")
        val jump = quotes.keyBy(SymbolKey()).process(QuoteJumpFunction(NAME)).name("quote jump")
        val bursts = BurstRule.entries.map { rule ->
            orders.filter(Counts(rule)).keyBy(BurstKey(rule)).process(BurstFunction(rule, NAME)).name(rule.type.name.lowercase())
        }
        val unmatched = fills.connect(orders).keyBy(FillOrderKey(), OrderKey()).process(FillMatchFunction(NAME)).name("fill without order")
        bursts.fold(stale.union(jump, unmatched)) { all, next -> all.union(next) }
            .sinkTo(AlertOutput.sink(settings, NAME)).name(AlertOutput.TOPIC)
    }
}

class FeedKey : KeySelector<Quote, String> {
    override fun getKey(value: Quote): String = "${value.market}|${value.broker}"
}

class FillOrderKey : KeySelector<Fill, String> {
    override fun getKey(value: Fill): String = value.orderId
}

class Counts(private val rule: BurstRule) : FilterFunction<OrderEvent> {
    override fun filter(value: OrderEvent): Boolean = rule.keyOf(value) != null
}

class BurstKey(private val rule: BurstRule) : KeySelector<OrderEvent, String> {
    override fun getKey(value: OrderEvent): String = rule.keyOf(value) ?: ""
}
