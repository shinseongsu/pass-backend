package com.pass.data.flink.application

import com.pass.data.flink.domain.Fill
import com.pass.data.flink.infrastructure.ClickHouseSink
import com.pass.data.flink.infrastructure.JobSettings
import com.pass.data.flink.infrastructure.KafkaInput
import com.pass.data.flink.infrastructure.Rows
import org.apache.flink.api.common.eventtime.WatermarkStrategy
import org.apache.flink.api.common.functions.MapFunction
import org.apache.flink.streaming.api.environment.StreamExecutionEnvironment

/**
 * today-pnl (08 7.3): every fill of `broker.execution` (and its backfill topic) → one row of `rt.execution_fill`; the
 * views `rt.pnl_today` (per account and symbol) and `rt.trading_today` (totals) add them up. One row per fill and no
 * running totals in Flink state: a job started again from any offset cannot double a sum, because the same fill is the
 * same row (ReplacingMergeTree key order_id + execution_no). The first start reads the topic from the beginning
 * (30 days kept), so the table matches the ledger for those days (check_rt.py).
 */
object TodayPnlJob {
    const val NAME = "today-pnl"

    fun build(env: StreamExecutionEnvironment, settings: JobSettings) {
        val topics = listOf("broker.execution", "broker.execution.backfill")
        env.fromSource(KafkaInput.source(settings, NAME, topics, fromEarliest = true), WatermarkStrategy.noWatermarks(), "broker.execution")
            .flatMap(ParseFills()).name("read fills")
            .map(FillRow()).name("fill rows")
            .sinkTo(ClickHouseSink(settings, "rt.execution_fill")).name("rt.execution_fill")
    }
}

class FillRow : MapFunction<Fill, String> {
    override fun map(value: Fill): String = Rows.fill(value)
}
