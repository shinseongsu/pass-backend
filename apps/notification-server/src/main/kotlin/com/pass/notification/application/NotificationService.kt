package com.pass.notification.application

import com.pass.notification.application.port.ChannelSender
import com.pass.notification.application.port.DeliveryStore
import com.pass.notification.domain.Audience
import com.pass.notification.domain.Channel
import com.pass.notification.domain.OutgoingMessage
import com.pass.notification.domain.RetryRules
import com.pass.notification.domain.SendResult
import com.pass.support.logging.LogMasking
import io.micrometer.core.instrument.MeterRegistry
import java.time.Clock

/**
 * Accepts a message once and delivers it (07 B7). The unique key (dedupeKey, channel) drops the same fact seen twice, so
 * Kafka redelivery and Grafana repeats send nothing new. USER messages are stored for the app (INBOX = delivered). OPERATOR
 * messages go to [operatorChannel]; a failed send stays FAILED and [retryDue] tries again. Kafka reading never waits on Slack
 * beyond the sender's own timeout, and a messenger outage never stops consuming (B10).
 */
class NotificationService(
    private val store: DeliveryStore,
    private val sender: ChannelSender,
    private val operatorChannel: Channel,
    private val clock: Clock,
    private val log: NotificationLog,
    private val meters: MeterRegistry,
) {
    fun accept(message: OutgoingMessage) {
        val channel = if (message.audience == Audience.USER) Channel.INBOX else operatorChannel
        val text = clean(message.text, message)
        val id = store.addIfNew(message, channel, text)
        if (id == null) {
            log.info("notification.deduplicated", "eventId" to message.eventId, "templateCode" to message.template.name, "channel" to channel.name)
            return
        }
        log.info("notification.received", "eventId" to message.eventId, "topic" to message.topic, "templateCode" to message.template.name,
            "channel" to channel.name)
        deliver(id, channel, text, message.template.name, attempts = 1)
    }

    /** 07 B9 `notification-retry`: due FAILED rows again. Returns how many were tried. */
    fun retryDue(limit: Int): Int {
        val due = store.due(clock.instant(), limit)
        due.forEach { deliver(it.id, it.channel, it.text, it.templateCode, it.attempts + 1) }
        return due.size
    }

    private fun deliver(id: String, channel: Channel, text: String, template: String, attempts: Int) {
        val outcome = if (channel == Channel.INBOX) com.pass.notification.application.port.SendOutcome(SendResult.SENT) else sender.send(channel, text)
        when (outcome.result) {
            SendResult.SENT -> store.markSent(id, clock.instant())
            SendResult.RETRYABLE -> store.markFailed(id, outcome.errorClass ?: "RETRYABLE", RetryRules.nextAttempt(attempts, clock.instant()))
            SendResult.PERMANENT_FAIL -> store.markFailed(id, outcome.errorClass ?: "PERMANENT", null)
        }
        meters.counter("pass.notification.sent", "channel", channel.name, "template", template, "result", outcome.result.name).increment()
        if (outcome.result == SendResult.SENT) log.info("notification.sent", "deliveryId" to id, "channel" to channel.name, "templateCode" to template)
        else log.warn("notification.failed", "deliveryId" to id, "channel" to channel.name, "templateCode" to template,
            "errorClass" to outcome.errorClass, "attempts" to attempts)
    }

    /** 07 B7 계좌번호를 넣지 않는 장치 3: the log masking shapes (account-like digits, tokens) run on every text. */
    private fun clean(text: String, message: OutgoingMessage): String {
        val masked = LogMasking.mask("message", text) as String
        if (masked != text) log.warn("notification.masked", "eventId" to message.eventId, "templateCode" to message.template.name)
        return masked.take(2000)
    }
}
