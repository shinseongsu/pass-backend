package com.pass.data.flink.application

import com.pass.data.flink.domain.AlertBook
import com.pass.data.flink.domain.AlertMessages
import com.pass.data.flink.domain.AlertState
import com.pass.data.flink.domain.AlertSubject
import com.pass.data.flink.domain.AlertType
import com.pass.data.flink.domain.DataAlert
import com.pass.data.flink.domain.Delay
import com.pass.data.flink.domain.LatencyMinute
import com.pass.data.flink.domain.MinuteBar
import com.pass.data.flink.domain.Observed
import com.pass.data.flink.domain.Thresholds
import com.pass.data.flink.infrastructure.AlertOutput
import com.pass.data.flink.infrastructure.ClickHouseSink
import com.pass.data.flink.infrastructure.JobSettings
import com.pass.data.flink.infrastructure.KafkaInput
import com.pass.data.flink.infrastructure.Rows
import org.apache.flink.api.common.eventtime.WatermarkStrategy
import org.apache.flink.api.common.functions.OpenContext
import org.apache.flink.api.common.state.ValueState
import org.apache.flink.api.common.state.ValueStateDescriptor
import org.apache.flink.api.common.typeinfo.TypeInformation
import org.apache.flink.api.java.functions.KeySelector
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment
import org.apache.flink.streaming.api.functions.KeyedProcessFunction
import org.apache.flink.util.Collector
import org.apache.flink.util.OutputTag

/**
 * pipeline-latency (08 7.3): the outbox topics and every `cdc.*` topic → delay per topic and minute
 * (`obs.pipeline_latency_1m`), `OUTBOX_DELIVERY_SLOW` (p95 > 5 s in a minute) and `CDC_LATENCY_HIGH` (p95 > 60 s three
 * minutes running). A minute is closed by the first record of a later minute or 5 seconds after it ended.
 * The personal topics `auth.*` are not read (08 4.2-2).
 */
object PipelineLatencyJob {
    const val NAME = "pipeline-latency"
    const val TOPICS = "^(trade\\.order-event|broker\\.execution|broker\\.account|risk\\.alert|risk\\.kill-switch|admin\\.audit|" +
        "corporate-action\\.schedule|instrument\\.updated|cdc\\..+)$"
    val ALERTS = OutputTag("alerts", TypeInformation.of(DataAlert::class.java))

    fun build(env: StreamExecutionEnvironment, settings: JobSettings) {
        val rows = env.fromSource(KafkaInput.pattern(settings, NAME, TOPICS), WatermarkStrategy.noWatermarks(), "outbox and cdc topics")
            .flatMap(ParseDelays()).name("read delays")
            .keyBy(TopicKey())
            .process(LatencyFunction(NAME)).name("delay per minute")
        rows.sinkTo(ClickHouseSink(settings, "obs.pipeline_latency_1m")).name("obs.pipeline_latency_1m")
        rows.getSideOutput(ALERTS).sinkTo(AlertOutput.sink(settings, NAME)).name(AlertOutput.TOPIC)
    }
}

class TopicKey : KeySelector<Delay, String> {
    override fun getKey(value: Delay): String = "${value.pipeline}|${value.source}"
}

class LatencyFunction(job: String) : KeyedProcessFunction<String, Delay, String>() {
    private val outbox = AlertBook(AlertType.OUTBOX_DELIVERY_SLOW, "flink:$job")
    private val cdc = AlertBook(AlertType.CDC_LATENCY_HIGH, "flink:$job")
    @Transient private lateinit var open: ValueState<LatencyMinute>
    @Transient private lateinit var alert: ValueState<AlertState>

    override fun open(openContext: OpenContext) {
        open = runtimeContext.getState(ValueStateDescriptor("minute", LatencyMinute::class.java))
        alert = runtimeContext.getState(ValueStateDescriptor("alert", AlertState::class.java))
    }

    override fun processElement(d: Delay, ctx: Context, out: Collector<String>) {
        val minute = MinuteBar.startOf(d.at)
        var current = open.value()
        if (current != null && minute > current.minute) { close(current, ctx.timerService().currentProcessingTime(), ctx, out); current = null }
        if (current != null && minute < current.minute) return
        val m = current ?: LatencyMinute().also { it.pipeline = d.pipeline; it.source = d.source; it.minute = minute }
        if (current == null) ctx.timerService().registerProcessingTimeTimer(minute + MinuteBar.MINUTE + CLOSE_AFTER)
        m.delays.add(d.millis)
        open.update(m)
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<String>) {
        val current = open.value() ?: return
        if (at >= current.minute + MinuteBar.MINUTE + CLOSE_AFTER) close(current, at, ctx, out)
    }

    private fun close(m: LatencyMinute, now: Long, ctx: Context, out: Collector<String>) {
        open.clear()
        out.collect(Rows.latency(m.pipeline, m.source, m.minute, m.delays, now))
        if (m.delays.size < Thresholds.LATENCY_MIN_EVENTS) return
        val p95 = m.p95()
        val state = alert.value() ?: AlertState()
        val isCdc = m.pipeline == "connect-analytics"
        val book = if (isCdc) cdc else outbox
        val limit = if (isCdc) Thresholds.CDC_P95 else Thresholds.OUTBOX_P95
        state.streak = if (p95 > limit) state.streak + 1 else 0
        val observed = Observed(p95.toString(), limit.toString(), "MILLISECONDS", m.minute, m.minute + MinuteBar.MINUTE)
        val subject = AlertSubject(pipeline = m.pipeline, topic = m.source)
        val key = book.key(m.pipeline, m.source)
        val needed = if (isCdc) Thresholds.CDC_MINUTES else 1
        val change = when {
            state.streak >= needed -> book.fire(state, key, subject, observed,
                if (isCdc) AlertMessages.cdcSlow(m.source, p95) else AlertMessages.outboxSlow(m.source, p95), now)
            p95 <= limit -> book.resolve(state, key, subject, observed, AlertMessages.latencyBack(m.source), now)
            else -> null
        }
        alert.update(state)
        change?.let { ctx.output(PipelineLatencyJob.ALERTS, it) }
    }

    private companion object {
        const val CLOSE_AFTER = 5_000L
    }
}
