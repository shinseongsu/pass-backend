package com.pass.data.flink.application

import com.pass.data.flink.domain.AlertBook
import com.pass.data.flink.domain.AlertMessages
import com.pass.data.flink.domain.AlertState
import com.pass.data.flink.domain.AlertSubject
import com.pass.data.flink.domain.AlertType
import com.pass.data.flink.domain.Decision
import com.pass.data.flink.domain.MinuteBar
import com.pass.data.flink.domain.MinuteCounts
import com.pass.data.flink.domain.Observed
import com.pass.data.flink.domain.Outcome
import com.pass.data.flink.domain.Thresholds
import com.pass.data.flink.domain.Window
import com.pass.data.flink.infrastructure.Rows
import java.util.Locale
import org.apache.flink.api.common.functions.OpenContext
import org.apache.flink.api.common.state.ListState
import org.apache.flink.api.common.state.ListStateDescriptor
import org.apache.flink.api.common.state.MapState
import org.apache.flink.api.common.state.MapStateDescriptor
import org.apache.flink.api.common.state.ValueState
import org.apache.flink.api.common.state.ValueStateDescriptor
import org.apache.flink.api.common.typeinfo.TypeInformation
import org.apache.flink.streaming.api.functions.KeyedProcessFunction
import org.apache.flink.util.Collector

/** Per broker: minute counts to `rt.broker_quality_1m`, and the failure-rate alert over the last minute (08 7.1). */
class BrokerQualityFunction(job: String) : KeyedProcessFunction<String, Decision, String>() {
    private val book = AlertBook(AlertType.BROKER_QUALITY_DROP, "flink:$job")
    @Transient private lateinit var minutes: MapState<Long, MinuteCounts>
    @Transient private lateinit var recent: ListState<Window.Point>
    @Transient private lateinit var alert: ValueState<AlertState>

    override fun open(openContext: OpenContext) {
        minutes = runtimeContext.getMapState(MapStateDescriptor("minutes", Long::class.javaObjectType, MinuteCounts::class.java))
        recent = runtimeContext.getListState(ListStateDescriptor("recent", TypeInformation.of(Window.Point::class.java)))
        alert = runtimeContext.getState(ValueStateDescriptor("alert", AlertState::class.java))
    }

    override fun processElement(d: Decision, ctx: Context, out: Collector<String>) {
        val now = ctx.timerService().currentProcessingTime()
        val minute = MinuteBar.startOf(d.at)
        val counts = minutes.get(minute) ?: MinuteCounts().also { it.minute = minute }
        counts.add(d)
        minutes.put(minute, counts)
        out.collect(Rows.brokerMinute(ctx.currentKey, counts, now))
        if (d.outcome == Outcome.REFUSED || d.outcome == Outcome.FILLED) return
        val points = Window.keep(recent.get().toList(), now, Thresholds.BROKER_WINDOW) +
            Window.Point(now, d.outcome == Outcome.FAILED || d.outcome == Outcome.UNKNOWN)
        recent.update(points)
        evaluate(ctx.currentKey, points, now, ctx)
        ctx.timerService().registerProcessingTimeTimer(now + Thresholds.BROKER_WINDOW + 1)
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<String>) {
        val points = Window.keep(recent.get().toList(), at, Thresholds.BROKER_WINDOW)
        recent.update(points)
        evaluate(ctx.currentKey, points, at, ctx)
        minutes.keys().filter { it < at - 2 * MinuteBar.MINUTE }.toList().forEach(minutes::remove)
    }

    private fun evaluate(broker: String, points: List<Window.Point>, now: Long, ctx: Context) {
        val state = alert.value() ?: AlertState()
        val rate = Window.failureRate(points)
        val failed = points.count { it.failed }
        val observed = Observed(String.format(Locale.ROOT, "%.2f", rate), Thresholds.BROKER_FAILURE_RATE.toString(), "RATIO",
            now - Thresholds.BROKER_WINDOW, now)
        val key = book.key(broker)
        val subject = AlertSubject(broker = broker)
        val change = if (points.size >= Thresholds.BROKER_MIN_ORDERS && rate > Thresholds.BROKER_FAILURE_RATE) {
            book.fire(state, key, subject, observed, AlertMessages.brokerDrop(broker, failed, points.size, rate), now)
        } else if (rate <= Thresholds.BROKER_FAILURE_RATE) {
            // Fewer than five orders but all failing keeps a firing alert; it resolves when failures drop (or none left).
            book.resolve(state, key, subject, observed, AlertMessages.brokerBack(broker), now)
        } else {
            null
        }
        change?.let { alert.update(state); ctx.output(BrokerQualityJob.ALERTS, it) }
    }
}
