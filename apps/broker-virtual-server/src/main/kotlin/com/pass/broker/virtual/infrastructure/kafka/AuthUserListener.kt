package com.pass.broker.virtual.infrastructure.kafka

import com.pass.broker.virtual.application.AccountService
import com.pass.broker.virtual.application.port.ConsumedEvent
import com.pass.contracts.event.AuthTopics
import com.pass.contracts.event.AuthUserPayload
import com.pass.contracts.event.UserEventType
import com.pass.support.kafka.EventReader
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

/**
 * `auth.user` (09 7장), group `broker-virtual.auth.user`: activated → open accounts, withdrawn → close them. One record at
 * a time; `processed_event` and the account change share one transaction. Unreadable records go straight to the DLQ,
 * other failures are retried in place (KafkaConfiguration, 01 7.4).
 */
@Component
class AuthUserListener(private val reader: EventReader, private val accounts: AccountService) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [AuthTopics.USER], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), AuthTopics.USER).envelope
        val payload = envelope.payload as AuthUserPayload
        val event = ConsumedEvent(envelope.eventId, envelope.eventType, record.topic(), record.partition(), record.offset(),
            envelope.aggregateId, envelope.aggregateVersion)
        when (payload.type) {
            UserEventType.ACTIVATED -> accounts.onActivated(GROUP, event, payload.userId)
            UserEventType.WITHDRAWN -> accounts.onWithdrawn(GROUP, event, payload.userId)
        }
    }

    companion object {
        const val GROUP = "broker-virtual.auth.user"
    }
}
