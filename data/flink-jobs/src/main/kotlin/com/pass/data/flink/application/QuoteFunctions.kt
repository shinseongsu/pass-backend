package com.pass.data.flink.application

import com.pass.data.flink.domain.AlertBook
import com.pass.data.flink.domain.AlertMessages
import com.pass.data.flink.domain.AlertState
import com.pass.data.flink.domain.AlertSubject
import com.pass.data.flink.domain.AlertType
import com.pass.data.flink.domain.DataAlert
import com.pass.data.flink.domain.Observed
import com.pass.data.flink.domain.PricePoint
import com.pass.data.flink.domain.Quote
import com.pass.data.flink.domain.Thresholds
import java.math.BigDecimal
import java.math.MathContext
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
 * QUOTE_STALE (08 7.1): a quote source of one market that was sending stops for 60 seconds (arrival time; no market
 * calendar, so it also fires once when the market closes, and resolves with the next quote).
 */
class QuoteStaleFunction(job: String) : KeyedProcessFunction<String, Quote, DataAlert>() {
    private val book = AlertBook(AlertType.QUOTE_STALE, "flink:$job")
    @Transient private lateinit var last: ValueState<Long>
    @Transient private lateinit var alert: ValueState<AlertState>

    override fun open(openContext: OpenContext) {
        last = runtimeContext.getState(ValueStateDescriptor("last", Long::class.javaObjectType))
        alert = runtimeContext.getState(ValueStateDescriptor("alert", AlertState::class.java))
    }

    override fun processElement(q: Quote, ctx: Context, out: Collector<DataAlert>) {
        val now = ctx.timerService().currentProcessingTime()
        if (last.value() == null) ctx.timerService().registerProcessingTimeTimer(now + Thresholds.QUOTE_STALE)
        last.update(now)
        val state = alert.value() ?: return
        book.resolve(state, book.key(q.market, q.broker), AlertSubject(broker = q.broker, market = q.market),
            Observed("0", "${Thresholds.QUOTE_STALE / 1000}", "SECONDS", now, now), AlertMessages.quoteBack(q.market, q.broker), now)
            ?.let { alert.update(state); out.collect(it) }
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<DataAlert>) {
        val seen = last.value() ?: return
        if (at - seen < Thresholds.QUOTE_STALE) { ctx.timerService().registerProcessingTimeTimer(seen + Thresholds.QUOTE_STALE); return }
        val (market, broker) = ctx.currentKey.split('|', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        val state = alert.value() ?: AlertState()
        val seconds = (at - seen) / 1000
        book.fire(state, book.key(market, broker), AlertSubject(broker = broker, market = market),
            Observed("$seconds", "${Thresholds.QUOTE_STALE / 1000}", "SECONDS", seen, at), AlertMessages.quoteStale(market, broker, seconds), at)
            ?.let { alert.update(state); out.collect(it) }
        last.clear()   // the next quote starts watching again (and resolves this alert)
    }
}

/** QUOTE_JUMP (08 7.1): within one minute the price moved more than 15%; resolves after 10 quiet minutes. */
class QuoteJumpFunction(job: String) : KeyedProcessFunction<String, Quote, DataAlert>() {
    private val book = AlertBook(AlertType.QUOTE_JUMP, "flink:$job")
    @Transient private lateinit var prices: ListState<PricePoint>
    @Transient private lateinit var lastJump: ValueState<Long>
    @Transient private lateinit var alert: ValueState<AlertState>

    override fun open(openContext: OpenContext) {
        prices = runtimeContext.getListState(ListStateDescriptor("prices", TypeInformation.of(PricePoint::class.java)))
        lastJump = runtimeContext.getState(ValueStateDescriptor("lastJump", Long::class.javaObjectType))
        alert = runtimeContext.getState(ValueStateDescriptor("alert", AlertState::class.java))
    }

    override fun processElement(q: Quote, ctx: Context, out: Collector<DataAlert>) {
        val now = ctx.timerService().currentProcessingTime()
        val kept = prices.get().filter { it.at > now - Thresholds.JUMP_WINDOW } + PricePoint.of(now, q.price)
        prices.update(kept)
        val values = kept.map { BigDecimal(it.price) }
        val low = values.min()
        if (low.signum() <= 0) return
        val rate = values.max().divide(low, MathContext.DECIMAL64).toDouble() - 1
        if (rate <= Thresholds.JUMP_RATE) return
        val state = alert.value() ?: AlertState()
        lastJump.update(now)
        ctx.timerService().registerProcessingTimeTimer(now + Thresholds.JUMP_QUIET)
        book.fire(state, book.key(q.market, q.symbol), AlertSubject(market = q.market, symbol = q.symbol),
            Observed(String.format(Locale.ROOT, "%.4f", rate), "${Thresholds.JUMP_RATE}", "RATIO", now - Thresholds.JUMP_WINDOW, now),
            AlertMessages.quoteJump(q.market, q.symbol, rate), now)?.let { alert.update(state); out.collect(it) }
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<DataAlert>) {
        val state = alert.value() ?: return
        if (at < (lastJump.value() ?: 0) + Thresholds.JUMP_QUIET) return
        val (market, symbol) = ctx.currentKey.split(':', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
        book.resolve(state, book.key(market, symbol), AlertSubject(market = market, symbol = symbol),
            Observed("0", "${Thresholds.JUMP_RATE}", "RATIO", at - Thresholds.JUMP_QUIET, at), AlertMessages.quoteCalm(market, symbol), at)
            ?.let { alert.update(state); out.collect(it) }
    }
}
