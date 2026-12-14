package com.pass.data.flink.application

import com.pass.data.flink.domain.AlertBook
import com.pass.data.flink.domain.AnswerPoint
import com.pass.data.flink.domain.AlertMessages
import com.pass.data.flink.domain.AlertState
import com.pass.data.flink.domain.AlertSubject
import com.pass.data.flink.domain.AlertType
import com.pass.data.flink.domain.DataAlert
import com.pass.data.flink.domain.Decision
import com.pass.data.flink.domain.Observed
import com.pass.data.flink.domain.Outcome
import com.pass.data.flink.domain.Thresholds
import java.util.Locale
import org.apache.flink.api.common.functions.OpenContext
import org.apache.flink.api.common.state.ListState
import org.apache.flink.api.common.state.ListStateDescriptor
import org.apache.flink.api.common.state.ValueState
import org.apache.flink.api.common.state.ValueStateDescriptor
import org.apache.flink.api.common.typeinfo.TypeInformation
import org.apache.flink.streaming.api.functions.KeyedProcessFunction
import org.apache.flink.util.Collector

/**
 * ORDER_REJECT_BURST (15단계에 더함, 08 7.1): more than half of the last minute's orders of one broker were rejected, of
 * any kind — risk unreachable, quotes gone stale, broker refusals (at least 5 orders). Fires on the order that crosses
 * the line; resolves when the share drops to half or below. Each point keeps its reject kind, so the message can name
 * the main reason.
 */
class RejectBurstFunction(job: String) : KeyedProcessFunction<String, Decision, DataAlert>() {
    private val book = AlertBook(AlertType.ORDER_REJECT_BURST, "flink:$job")
    @Transient private lateinit var recent: ListState<AnswerPoint>
    @Transient private lateinit var alert: ValueState<AlertState>

    override fun open(openContext: OpenContext) {
        recent = runtimeContext.getListState(ListStateDescriptor("recent", TypeInformation.of(AnswerPoint::class.java)))
        alert = runtimeContext.getState(ValueStateDescriptor("alert", AlertState::class.java))
    }

    override fun processElement(d: Decision, ctx: Context, out: Collector<DataAlert>) {
        if (d.outcome == Outcome.FILLED) return
        val now = ctx.timerService().currentProcessingTime()
        val point = AnswerPoint().also { it.at = now; it.rejectKind = if (d.rejected) d.rejectKind ?: "REJECTED" else "" }
        evaluate(ctx.currentKey, kept(now) + point, now, out)
        ctx.timerService().registerProcessingTimeTimer(now + Thresholds.BROKER_WINDOW + 1)
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<DataAlert>) = evaluate(ctx.currentKey, kept(at), at, out)

    private fun kept(now: Long) = recent.get().filter { it.at > now - Thresholds.BROKER_WINDOW }

    private fun evaluate(broker: String, points: List<AnswerPoint>, now: Long, out: Collector<DataAlert>) {
        recent.update(points)
        val rejected = points.filter { it.rejectKind.isNotEmpty() }
        val rate = if (points.isEmpty()) 0.0 else rejected.size.toDouble() / points.size
        val state = alert.value() ?: AlertState()
        val observed = Observed(String.format(Locale.ROOT, "%.2f", rate), Thresholds.REJECT_RATE.toString(), "RATIO",
            now - Thresholds.BROKER_WINDOW, now)
        val key = book.key(broker)
        val subject = AlertSubject(broker = broker)
        val main = rejected.groupingBy { it.rejectKind }.eachCount().maxByOrNull { it.value }?.key
        val change = when {
            points.size >= Thresholds.REJECT_MIN_ORDERS && rate > Thresholds.REJECT_RATE ->
                book.fire(state, key, subject, observed, AlertMessages.rejectBurst(broker, rejected.size, points.size, main), now)
            rate <= Thresholds.REJECT_RATE -> book.resolve(state, key, subject, observed, AlertMessages.rejectCalm(broker), now)
            else -> null
        }
        change?.let { alert.update(state); out.collect(it) }
    }
}
