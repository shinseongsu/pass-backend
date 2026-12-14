package com.pass.notification.domain

import java.time.Duration
import java.time.Instant

/**
 * Who a message is for (09 15장 07: 알림은 Slack(운영자용) + 사용자용). A USER message names its owner and stays in the app
 * (INBOX); app push and mail are later decisions. OPERATOR messages go to the operators' Slack, or the log without a webhook.
 */
enum class Audience { USER, OPERATOR }

enum class Severity { INFO, WARN, CRIT }

enum class Channel { INBOX, SLACK, LOG }

/** PENDING → SENT, or FAILED (retried with [RetryRules]) → DEAD after the last attempt. */
enum class DeliveryStatus { PENDING, SENT, FAILED, DEAD }

/** 07 B7 템플릿. The text is made by [Messages]; codes are what the screen and logs show. */
enum class TemplateCode { EXECUTION_FILLED, ORDER_REJECTED, ORDER_UNKNOWN, RISK_ALERT, BROKER_HEALTH, GRAFANA_ALERT, CA_DIVIDEND, CA_SPLIT, DATA_ALERT }

/** One message to deliver. [dedupeKey] is stable across redeliveries of the same fact (07 B4). */
data class OutgoingMessage(
    val dedupeKey: String,
    val audience: Audience,
    val userId: String?,
    val template: TemplateCode,
    val severity: Severity,
    val text: String,
    val eventId: String?,
    val topic: String?,
    val occurredAt: Instant,
    val traceId: String?,
) {
    init {
        require(audience == Audience.OPERATOR || !userId.isNullOrBlank()) { "a user message needs its owner" }
        require(dedupeKey.length <= 160) { "dedupe key fits notification_delivery.dedupe_key" }
    }
}

/** What a channel answered (07 B3 `SendResult`). */
enum class SendResult { SENT, RETRYABLE, PERMANENT_FAIL }

/** 07 B7 발송과 재시도: up to [MAX_ATTEMPTS] tries, waiting 1, 2, 4, 8 minutes between them. */
object RetryRules {
    const val MAX_ATTEMPTS = 5

    fun nextAttempt(attempts: Int, now: Instant): Instant? =
        if (attempts >= MAX_ATTEMPTS) null else now.plus(Duration.ofMinutes(1L shl (attempts - 1).coerceIn(0, 3)))
}
