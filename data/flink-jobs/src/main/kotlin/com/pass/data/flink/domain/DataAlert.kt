package com.pass.data.flink.domain

/** 08 7.1 표. The default severity of each kind; the condition lives with the job that checks it. */
enum class AlertType(val severity: String) {
    CDC_LATENCY_HIGH("WARNING"),
    OUTBOX_DELIVERY_SLOW("CRITICAL"),
    QUOTE_STALE("WARNING"),
    QUOTE_JUMP("WARNING"),
    ORDER_UNKNOWN_BURST("CRITICAL"),
    EXECUTION_WITHOUT_ORDER("CRITICAL"),
    STRATEGY_ORDER_BURST("WARNING"),
    BROKER_QUALITY_DROP("CRITICAL"),
    /** 15단계에 더함: rejections of any kind (risk down, quote feed down, broker refusals) over half of the last minute's orders. */
    ORDER_REJECT_BURST("WARNING"),
}

/** What the alert is about (08 7.1 `subject`). Only the fields that apply are set. */
data class AlertSubject(
    val broker: String? = null,
    val market: String? = null,
    val symbol: String? = null,
    val pipeline: String? = null,
    val topic: String? = null,
    val strategy: String? = null,
)

/** The measured value against its threshold over a window (08 7.1 `observed`). Numbers as text, like every event. */
data class Observed(val value: String, val threshold: String, val unit: String, val windowStart: Long, val windowEnd: Long)

/**
 * One `data.alert` (08 7.1): [state] FIRING or RESOLVED. [version] grows with every state change of the same
 * [dedupeKey] (see [AlertBook]); receivers drop a version they already have.
 */
data class DataAlert(
    val type: AlertType,
    val state: String,
    val dedupeKey: String,
    val version: Long,
    val subject: AlertSubject,
    val observed: Observed,
    val message: String,
    val firstSeenAt: Long,
    val occurredAt: Long,
    val producer: String,
) {
    val firing: Boolean get() = state == FIRING

    companion object {
        const val FIRING = "FIRING"
        const val RESOLVED = "RESOLVED"
        const val RUNBOOK = "docs/architecture/08-데이터-관측.md#10-장애-상황과-대응"
    }
}
