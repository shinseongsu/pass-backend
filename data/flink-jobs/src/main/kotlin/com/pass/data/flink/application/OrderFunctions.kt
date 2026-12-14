package com.pass.data.flink.application

import com.pass.data.flink.domain.AlertBook
import com.pass.data.flink.domain.AlertMessages
import com.pass.data.flink.domain.AlertState
import com.pass.data.flink.domain.AlertSubject
import com.pass.data.flink.domain.AlertType
import com.pass.data.flink.domain.BurstRule
import com.pass.data.flink.domain.DataAlert
import com.pass.data.flink.domain.Fill
import com.pass.data.flink.domain.Observed
import com.pass.data.flink.domain.OrderEvent
import com.pass.data.flink.domain.Thresholds
import org.apache.flink.api.common.functions.OpenContext
import org.apache.flink.api.common.state.ListState
import org.apache.flink.api.common.state.ListStateDescriptor
import org.apache.flink.api.common.state.MapState
import org.apache.flink.api.common.state.MapStateDescriptor
import org.apache.flink.api.common.state.ValueState
import org.apache.flink.api.common.state.ValueStateDescriptor
import org.apache.flink.streaming.api.functions.KeyedProcessFunction
import org.apache.flink.streaming.api.functions.co.KeyedCoProcessFunction
import org.apache.flink.util.Collector

/** ORDER_UNKNOWN_BURST and STRATEGY_ORDER_BURST (08 7.1): at least [BurstRule.count] events within [BurstRule.window]. */
class BurstFunction(private val rule: BurstRule, job: String) : KeyedProcessFunction<String, OrderEvent, DataAlert>() {
    private val book = AlertBook(rule.type, "flink:$job")
    @Transient private lateinit var times: ListState<Long>
    @Transient private lateinit var alert: ValueState<AlertState>

    override fun open(openContext: OpenContext) {
        times = runtimeContext.getListState(ListStateDescriptor("times", Long::class.javaObjectType))
        alert = runtimeContext.getState(ValueStateDescriptor("alert", AlertState::class.java))
    }

    override fun processElement(e: OrderEvent, ctx: Context, out: Collector<DataAlert>) {
        val now = ctx.timerService().currentProcessingTime()
        val kept = times.get().filter { it > now - rule.window } + now
        times.update(kept)
        ctx.timerService().registerProcessingTimeTimer(now + rule.window + 1)
        if (kept.size >= rule.count) change(ctx.currentKey, kept.size, now, out, fire = true)
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<DataAlert>) {
        val kept = times.get().filter { it > at - rule.window }
        times.update(kept)
        if (kept.size < rule.count) change(ctx.currentKey, kept.size, at, out, fire = false)
    }

    private fun change(key: String, count: Int, now: Long, out: Collector<DataAlert>, fire: Boolean) {
        val state = alert.value() ?: AlertState()
        val observed = Observed("$count", "${rule.count}", "COUNT", now - rule.window, now)
        val alertKey = book.key(key)
        val event = if (fire) book.fire(state, alertKey, rule.subject(key), observed, rule.fired(key, count), now)
        else book.resolve(state, alertKey, rule.subject(key), observed, rule.calm(key), now)
        event?.let { alert.update(state); out.collect(it) }
    }
}

/**
 * EXECUTION_WITHOUT_ORDER (08 7.1): a fill whose order did not move (no `trade.order-event` naming that execution
 * number) within 30 seconds. One alert per order; it resolves when the order event comes after all.
 */
class FillMatchFunction(job: String) : KeyedCoProcessFunction<String, Fill, OrderEvent, DataAlert>() {
    private val book = AlertBook(AlertType.EXECUTION_WITHOUT_ORDER, "flink:$job")
    @Transient private lateinit var waiting: MapState<String, Long>
    @Transient private lateinit var applied: MapState<String, Boolean>
    @Transient private lateinit var alert: ValueState<AlertState>

    override fun open(openContext: OpenContext) {
        val ttl = BrokerQualityJob.dayTtl()
        waiting = runtimeContext.getMapState(MapStateDescriptor("waiting", String::class.java, Long::class.javaObjectType).apply { enableTimeToLive(ttl) })
        applied = runtimeContext.getMapState(MapStateDescriptor("applied", String::class.java, Boolean::class.javaObjectType).apply { enableTimeToLive(ttl) })
        alert = runtimeContext.getState(ValueStateDescriptor("alert", AlertState::class.java).apply { enableTimeToLive(ttl) })
    }

    override fun processElement1(fill: Fill, ctx: Context, out: Collector<DataAlert>) {
        if (applied.contains(fill.executionNo) || waiting.contains(fill.executionNo)) return
        val deadline = ctx.timerService().currentProcessingTime() + Thresholds.FILL_WITHOUT_ORDER
        waiting.put(fill.executionNo, deadline)
        ctx.timerService().registerProcessingTimeTimer(deadline)
    }

    override fun processElement2(e: OrderEvent, ctx: Context, out: Collector<DataAlert>) {
        val no = e.lastFillNo ?: return
        applied.put(no, true)
        waiting.remove(no)
        if (!waiting.isEmpty) return
        val state = alert.value() ?: return
        val now = ctx.timerService().currentProcessingTime()
        book.resolve(state, book.key(e.orderId), AlertSubject(broker = e.broker, market = e.market), observed(0, now),
            AlertMessages.fillMatched(e.orderId), now)?.let { alert.update(state); out.collect(it) }
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<DataAlert>) {
        val late = waiting.entries().filter { it.value <= at }.map { it.key }
        if (late.isEmpty()) return
        val state = alert.value() ?: AlertState()
        book.fire(state, book.key(ctx.currentKey), AlertSubject(), observed(late.size, at),
            AlertMessages.fillWithoutOrder(ctx.currentKey, late.first()), at)?.let { alert.update(state); out.collect(it) }
    }

    private fun observed(count: Int, now: Long) =
        Observed("$count", "0", "FILLS", now - Thresholds.FILL_WITHOUT_ORDER, now)
}
