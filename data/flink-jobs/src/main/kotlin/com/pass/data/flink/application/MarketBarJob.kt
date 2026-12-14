package com.pass.data.flink.application

import com.pass.data.flink.domain.BarRules
import com.pass.data.flink.domain.MinuteBar
import com.pass.data.flink.domain.Quote
import com.pass.data.flink.infrastructure.ClickHouseSink
import com.pass.data.flink.infrastructure.JobSettings
import com.pass.data.flink.infrastructure.KafkaInput
import com.pass.data.flink.infrastructure.Rows
import org.apache.flink.api.common.eventtime.WatermarkStrategy
import org.apache.flink.api.common.functions.OpenContext
import org.apache.flink.api.common.state.ValueState
import org.apache.flink.api.common.state.ValueStateDescriptor
import org.apache.flink.api.java.functions.KeySelector
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment
import org.apache.flink.streaming.api.functions.KeyedProcessFunction
import org.apache.flink.util.Collector

/**
 * market-bar-1m (08 7.3): `market.quote` → 1-minute bars per symbol by trade time → `rt.market_bar_1m`. The bar being
 * built is written every [LIVE] while it changes, and once more when the next minute starts; a quote up to 10 seconds
 * late still corrects the previous minute (BarRules). Each write has a newer version, so ClickHouse keeps the last.
 * The Iceberg copy (`silver.market_bar_1m`) is not written yet (08 7.3 메모).
 */
object MarketBarJob {
    const val NAME = "market-bar-1m"
    const val LIVE = 5_000L

    fun build(env: StreamExecutionEnvironment, settings: JobSettings) {
        env.fromSource(KafkaInput.source(settings, NAME, listOf("market.quote")), WatermarkStrategy.noWatermarks(), "market.quote")
            .flatMap(ParseQuotes()).name("read quotes")
            .keyBy(SymbolKey())
            .process(BarFunction()).name("1-minute bars")
            .sinkTo(ClickHouseSink(settings, "rt.market_bar_1m")).name("rt.market_bar_1m")
    }
}

class SymbolKey : KeySelector<Quote, String> {
    override fun getKey(value: Quote): String = "${value.market}:${value.symbol}"
}

class BarFunction : KeyedProcessFunction<String, Quote, String>() {
    @Transient private lateinit var current: ValueState<MinuteBar>
    @Transient private lateinit var previous: ValueState<MinuteBar>
    @Transient private lateinit var timer: ValueState<Long>

    override fun open(openContext: OpenContext) {
        current = runtimeContext.getState(ValueStateDescriptor("current", MinuteBar::class.java))
        previous = runtimeContext.getState(ValueStateDescriptor("previous", MinuteBar::class.java))
        timer = runtimeContext.getState(ValueStateDescriptor("timer", Long::class.javaObjectType))
    }

    override fun processElement(quote: Quote, ctx: Context, out: Collector<String>) {
        val now = ctx.timerService().currentProcessingTime()
        val bar = current.value()
        when (BarRules.slot(bar, quote, now)) {
            BarRules.Slot.CURRENT -> bar!!.add(quote).also { current.update(bar) }
            BarRules.Slot.NEXT -> {
                bar?.let { emit(it, now, out); previous.update(it) }
                current.update(MinuteBar.of(quote).also { it.add(quote) })
            }
            BarRules.Slot.PREVIOUS -> previous.value()?.let { it.add(quote); emit(it, now, out); previous.update(it) }
            BarRules.Slot.TOO_LATE -> Unit
        }
        if (timer.value() == null) {
            ctx.timerService().registerProcessingTimeTimer(now + MarketBarJob.LIVE)
            timer.update(now + MarketBarJob.LIVE)
        }
    }

    override fun onTimer(at: Long, ctx: OnTimerContext, out: Collector<String>) {
        timer.clear()
        val bar = current.value() ?: return
        if (bar.changed) { emit(bar, at, out); current.update(bar) }
        // No quote for two minutes: the symbol is quiet (market closed); drop the state until the next quote.
        if (at > bar.start + 3 * MinuteBar.MINUTE) { current.clear(); previous.clear(); return }
        ctx.timerService().registerProcessingTimeTimer(at + MarketBarJob.LIVE)
        timer.update(at + MarketBarJob.LIVE)
    }

    private fun emit(bar: MinuteBar, now: Long, out: Collector<String>) {
        out.collect(Rows.bar(bar, now))
        bar.changed = false
    }
}
