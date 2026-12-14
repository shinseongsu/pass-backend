package com.pass.data.flink.domain

/** Broker answers of one minute (`rt.broker_quality_1m`). A POJO for Flink keyed state. */
class MinuteCounts {
    var minute: Long = 0
    var decided: Int = 0
    var accepted: Int = 0
    var failed: Int = 0
    var unknown: Int = 0
    var refused: Int = 0
    var filled: Int = 0
    var acceptMillis: MutableList<Long> = mutableListOf()

    fun add(d: Decision) {
        when (d.outcome) {
            Outcome.ACCEPTED -> { decided++; accepted++; d.acceptMillis?.let(acceptMillis::add) }
            Outcome.FAILED -> { decided++; failed++ }
            Outcome.UNKNOWN -> { decided++; failed++; unknown++ }
            Outcome.REFUSED -> refused++
            Outcome.FILLED -> filled++
        }
    }

    fun acceptP95(): Double? = Percentiles.of(acceptMillis, 0.95)
}

/** The delays of one topic in one minute (`obs.pipeline_latency_1m`). A POJO for Flink keyed state. */
class LatencyMinute {
    var pipeline: String = ""
    var source: String = ""
    var minute: Long = 0
    var delays: MutableList<Long> = mutableListOf()

    fun p95(): Double = Percentiles.of(delays, 0.95) ?: 0.0
}

/** One price at its arrival time (QUOTE_JUMP window). A POJO for Flink list state; the price as text. */
class PricePoint {
    var at: Long = 0
    var price: String = "0"

    companion object {
        fun of(at: Long, price: java.math.BigDecimal) = PricePoint().also { it.at = at; it.price = price.toPlainString() }
    }
}

/** One order answer at its arrival time (ORDER_REJECT_BURST window); [rejectKind] empty = not rejected. A POJO. */
class AnswerPoint {
    var at: Long = 0
    var rejectKind: String = ""
}

object Percentiles {
    /** Nearest-rank percentile (exact over the kept values), or null when there is none. */
    fun of(values: List<Long>, p: Double): Double? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val rank = Math.ceil(p * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1].toDouble()
    }
}

/**
 * Times of events inside a sliding window (alert rules of 08 7.1: "10분 안에 3건", "1분 안에 20건", failure rate).
 * Pure: the caller keeps the list in Flink state. [failed] marks the events that count against the rate.
 */
object Window {
    data class Point(val at: Long, val failed: Boolean)

    fun keep(points: List<Point>, now: Long, length: Long): List<Point> = points.filter { it.at > now - length }

    fun failureRate(points: List<Point>): Double = if (points.isEmpty()) 0.0 else points.count { it.failed }.toDouble() / points.size
}

/** 08 7.1 기준값 (사용자가 14장에서 조정). Milliseconds unless the name says otherwise. */
object Thresholds {
    const val BROKER_WINDOW = 60_000L
    const val BROKER_MIN_ORDERS = 5
    const val BROKER_FAILURE_RATE = 0.2
    const val REJECT_MIN_ORDERS = 5
    const val REJECT_RATE = 0.5
    const val UNKNOWN_WINDOW = 600_000L
    const val UNKNOWN_COUNT = 3
    const val STRATEGY_WINDOW = 60_000L
    const val STRATEGY_COUNT = 20
    const val QUOTE_STALE = 60_000L
    const val QUOTE_ACTIVE = 600_000L
    const val JUMP_WINDOW = 60_000L
    const val JUMP_RATE = 0.15
    const val JUMP_QUIET = 600_000L
    const val FILL_WITHOUT_ORDER = 30_000L
    const val OUTBOX_P95 = 5_000.0
    const val CDC_P95 = 60_000.0
    const val CDC_MINUTES = 3
    const val LATENCY_MIN_EVENTS = 3
}
