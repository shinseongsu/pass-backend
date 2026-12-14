package com.pass.contracts.event

import java.time.Instant

/** `data.alert` (08 7.1): sent by the Flink jobs, read by notification-server (운영자 알림). Key = dedupeKey. */
object DataTopics {
    const val ALERT = "data.alert"
}

object DataEventTypes {
    const val ALERT_FIRED = "data.alert.fired"
    const val ALERT_RESOLVED = "data.alert.resolved"
}

/** What the alert is about; only the fields that apply are set (08 7.1 `subject`). */
data class DataAlertSubject(
    val broker: String? = null,
    val market: String? = null,
    val symbol: String? = null,
    val pipeline: String? = null,
    val topic: String? = null,
    val strategy: String? = null,
)

/** The measured value against its threshold (decimal strings) over [windowStart, windowEnd]. */
data class DataAlertObserved(
    val value: String,
    val threshold: String,
    val unit: String,
    val windowStart: Instant,
    val windowEnd: Instant,
)

/**
 * `data.alert` payload (08 7.1). `aggregateId` = [dedupeKey]; `aggregateVersion` grows with every state change of the
 * key (the change time in milliseconds), so receivers drop a version they already applied. An alert only informs:
 * nothing turns the kill switch on from it (risk decides on its own data).
 */
data class DataAlertPayload(
    /** CDC_LATENCY_HIGH, OUTBOX_DELIVERY_SLOW, QUOTE_STALE, QUOTE_JUMP, ORDER_UNKNOWN_BURST, EXECUTION_WITHOUT_ORDER, STRATEGY_ORDER_BURST, BROKER_QUALITY_DROP, ORDER_REJECT_BURST. */
    val alertType: String,
    /** INFO, WARNING, CRITICAL (RESOLVED is always INFO). */
    val severity: String,
    /** FIRING, RESOLVED. */
    val state: String,
    val dedupeKey: String,
    val subject: DataAlertSubject,
    val observed: DataAlertObserved,
    val message: String,
    val firstSeenAt: Instant,
    val runbook: String? = null,
)
