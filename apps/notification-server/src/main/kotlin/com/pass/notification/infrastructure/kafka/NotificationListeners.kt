package com.pass.notification.infrastructure.kafka

import com.pass.contracts.event.AccountCorporateActionPayload
import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.DataAlertPayload
import com.pass.contracts.event.RiskAlertPayload
import com.pass.contracts.event.TradeOrderPayload
import com.pass.notification.application.EventMessages
import com.pass.notification.application.NotificationService
import com.pass.notification.application.port.HealthStates
import com.pass.notification.application.port.InstrumentNames
import com.pass.support.kafka.EventReader
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

/**
 * 07 B7 구독, one group per topic (`notification.<topic>`, 01 7.3). A new group starts at the latest offset: a first start
 * must not send a month of old fills. Unreadable records go to `<topic>.dlq` at once, other failures retry (configuration).
 * A messenger failure is not a listener failure: the row stays FAILED and the retry job sends it (B10).
 */
@Component
class NotificationListeners(
    private val reader: EventReader,
    private val service: NotificationService,
    private val health: HealthStates,
    private val names: InstrumentNames,
) {
    @KafkaListener(id = "notification.broker.execution", groupId = "notification.broker.execution", topics = [EventMessages.TOPIC_EXECUTION],
        properties = ["auto.offset.reset=latest"])
    fun execution(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), EventMessages.TOPIC_EXECUTION).envelope
        EventMessages.execution(envelope, envelope.payload as BrokerExecutionPayload, names)?.let(service::accept)
    }

    @KafkaListener(id = "notification.trade.order-event", groupId = "notification.trade.order-event", topics = [EventMessages.TOPIC_ORDER],
        properties = ["auto.offset.reset=latest"])
    fun order(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), EventMessages.TOPIC_ORDER).envelope
        EventMessages.order(envelope, envelope.payload as TradeOrderPayload, names)?.let(service::accept)
    }

    /** 09 4.2-2: only `broker.account.corporate-action`; a reset is the user's own action and sends nothing. */
    @KafkaListener(id = "notification.broker.account", groupId = "notification.broker.account", topics = [EventMessages.TOPIC_ACCOUNT],
        properties = ["auto.offset.reset=latest"])
    fun account(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), EventMessages.TOPIC_ACCOUNT).envelope
        (envelope.payload as? AccountCorporateActionPayload)?.let { EventMessages.corporateAction(envelope, it, names) }?.let(service::accept)
    }

    @KafkaListener(id = "notification.risk.alert", groupId = "notification.risk.alert", topics = [EventMessages.TOPIC_RISK],
        properties = ["auto.offset.reset=latest"])
    fun risk(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), EventMessages.TOPIC_RISK).envelope
        service.accept(EventMessages.riskAlert(envelope, envelope.payload as RiskAlertPayload))
    }

    @KafkaListener(id = "notification.broker.health", groupId = "notification.broker.health", topics = [EventMessages.TOPIC_HEALTH],
        properties = ["auto.offset.reset=latest"])
    fun health(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), EventMessages.TOPIC_HEALTH).envelope
        val payload = envelope.payload as BrokerHealthPayload
        if (health.changed(envelope.aggregateId, payload.status, envelope.aggregateVersion)) service.accept(EventMessages.health(envelope, payload))
    }

    /** 08 7.1: Flink data alerts for operators. The topic has one partition; a later version of a key replaces the earlier. */
    @KafkaListener(id = "notification.data.alert", groupId = "notification.data.alert", topics = [EventMessages.TOPIC_DATA_ALERT],
        properties = ["auto.offset.reset=latest"])
    fun dataAlert(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), EventMessages.TOPIC_DATA_ALERT).envelope
        service.accept(EventMessages.dataAlert(envelope, envelope.payload as DataAlertPayload))
    }
}
