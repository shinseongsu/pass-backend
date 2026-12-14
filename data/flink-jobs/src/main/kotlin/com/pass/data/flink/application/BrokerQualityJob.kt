package com.pass.data.flink.application

import com.pass.data.flink.domain.DataAlert
import com.pass.data.flink.domain.Decision
import com.pass.data.flink.domain.OrderEvent
import com.pass.data.flink.domain.OrderSteps
import com.pass.data.flink.infrastructure.AlertOutput
import com.pass.data.flink.infrastructure.ClickHouseSink
import com.pass.data.flink.infrastructure.JobSettings
import com.pass.data.flink.infrastructure.KafkaInput
import com.pass.data.flink.infrastructure.Rows
import java.time.Duration
import org.apache.flink.api.common.eventtime.WatermarkStrategy
import org.apache.flink.api.common.functions.OpenContext
import org.apache.flink.api.common.state.StateTtlConfig
import org.apache.flink.api.common.state.ValueState
import org.apache.flink.api.common.state.ValueStateDescriptor
import org.apache.flink.api.common.typeinfo.TypeInformation
import org.apache.flink.api.java.functions.KeySelector
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment
import org.apache.flink.streaming.api.functions.KeyedProcessFunction
import org.apache.flink.util.Collector
import org.apache.flink.util.OutputTag

/**
 * broker-quality (08 7.3): `trade.order-event` → per order its steps (`rt.order_quality`) → per broker and minute the
 * answers (`rt.broker_quality_1m`) and `BROKER_QUALITY_DROP` when more than 20% of the last minute's orders failed on
 * the broker side (at least 5 orders), `ORDER_REJECT_BURST` when more than half were rejected of any kind (15단계에 더함).
 * The alerts fire on the order that crosses the line, not at a window's end.
 */
object BrokerQualityJob {
    const val NAME = "broker-quality"
    val DECISIONS = OutputTag("decisions", TypeInformation.of(Decision::class.java))
    val ALERTS = OutputTag("alerts", TypeInformation.of(DataAlert::class.java))

    fun build(env: StreamExecutionEnvironment, settings: JobSettings) {
        val steps = env.fromSource(KafkaInput.source(settings, NAME, listOf("trade.order-event")), WatermarkStrategy.noWatermarks(), "trade.order-event")
            .flatMap(ParseOrders()).name("read order events")
            .keyBy(OrderKey())
            .process(OrderStepsFunction()).name("order steps")
        steps.sinkTo(ClickHouseSink(settings, "rt.order_quality")).name("rt.order_quality")
        val decisions = steps.getSideOutput(DECISIONS).keyBy(BrokerKey())
        val minutes = decisions.process(BrokerQualityFunction(NAME)).name("broker answers")
        minutes.sinkTo(ClickHouseSink(settings, "rt.broker_quality_1m")).name("rt.broker_quality_1m")
        val rejects = decisions.process(RejectBurstFunction(NAME)).name("reject burst")
        minutes.getSideOutput(ALERTS).union(rejects).sinkTo(AlertOutput.sink(settings, NAME)).name(AlertOutput.TOPIC)
    }

    /** Per-order state is dropped a day after its last change (an order's events come within its trading day). */
    fun dayTtl(): StateTtlConfig = StateTtlConfig.newBuilder(Duration.ofDays(1)).build()
}

class OrderKey : KeySelector<OrderEvent, String> {
    override fun getKey(value: OrderEvent): String = value.orderId
}

class BrokerKey : KeySelector<Decision, String> {
    override fun getKey(value: Decision): String = value.broker
}

class OrderStepsFunction : KeyedProcessFunction<String, OrderEvent, String>() {
    @Transient private lateinit var steps: ValueState<OrderSteps>

    override fun open(openContext: OpenContext) {
        steps = runtimeContext.getState(ValueStateDescriptor("steps", OrderSteps::class.java).apply { enableTimeToLive(BrokerQualityJob.dayTtl()) })
    }

    override fun processElement(event: OrderEvent, ctx: Context, out: Collector<String>) {
        val order = steps.value() ?: OrderSteps()
        val before = order.version
        val decision = order.apply(event)
        if (order.version == before) return
        steps.update(order)
        out.collect(Rows.order(order))
        decision?.let { ctx.output(BrokerQualityJob.DECISIONS, it) }
    }
}
