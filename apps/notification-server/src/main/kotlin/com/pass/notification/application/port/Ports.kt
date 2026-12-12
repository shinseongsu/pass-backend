package com.pass.notification.application.port

import com.pass.notification.domain.Channel
import com.pass.notification.domain.DeliveryStatus
import com.pass.notification.domain.OutgoingMessage
import com.pass.notification.domain.SendResult
import java.time.Instant

/** A stored delivery row (07 B4 `notification_delivery`). */
data class Delivery(
    val id: String,
    val channel: Channel,
    val templateCode: String,
    val severity: String,
    val text: String,
    val status: DeliveryStatus,
    val attempts: Int,
    val createdAt: Instant,
)

interface DeliveryStore {
    /** Adds the row unless (dedupeKey, channel) exists. Returns the new row's ID, or null for a duplicate. */
    fun addIfNew(message: OutgoingMessage, channel: Channel, text: String): String?

    fun markSent(id: String, at: Instant)

    /** A failed try: FAILED with the next attempt time, or DEAD when [nextAttempt] is null. */
    fun markFailed(id: String, errorClass: String, nextAttempt: Instant?)

    /** FAILED or PENDING rows whose next attempt is due, oldest first. */
    fun due(now: Instant, limit: Int): List<Delivery>

    /** The user's own INBOX messages, newest first. */
    fun inbox(userId: String, from: Instant?, to: Instant?, limit: Int): List<Delivery>

    fun deleteOlderThan(before: Instant, limit: Int): Int
}

/** One channel's sender (07 B3 `NotificationChannel`). Never throws: failures come back as [SendResult]. */
fun interface ChannelSender {
    fun send(channel: Channel, text: String): SendOutcome
}

data class SendOutcome(val result: SendResult, val errorClass: String? = null)

/** broker.health last status per key (07 B7: 상태 바뀔 때만). */
fun interface HealthStates {
    /** Records [status] at [version] and returns true when it differs from the stored newer-or-older state. */
    fun changed(key: String, status: String, version: Long): Boolean
}

/**
 * 종목 이름 for user messages (결정 A4: "삼성전자(005930)"). Null when unknown or instrument could not answer: the message
 * then shows the code only. Must never throw and must answer fast (it runs on the Kafka listener thread).
 */
fun interface InstrumentNames {
    fun name(exchange: String, symbol: String): String?

    companion object {
        val NONE = InstrumentNames { _, _ -> null }
    }
}
