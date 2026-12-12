package com.pass.risk.infrastructure.kafka

import com.pass.contracts.event.TradeOrderPayload
import com.pass.contracts.event.TradeTopics
import com.pass.risk.application.ReservationService
import com.pass.risk.application.port.ConsumedEvent
import com.pass.support.kafka.EventReader
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

/**
 * `trade.order-event` (05 7-4), group `risk.trade.order-event`, one record at a time from the beginning: reservations are
 * confirmed or released in order. Unreadable records go straight to the DLQ, other failures retry (RiskConfiguration).
 */
@Component
class TradeOrderEventListener(private val reader: EventReader, private val reservations: ReservationService) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [TradeTopics.ORDER_EVENT], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), TradeTopics.ORDER_EVENT).envelope
        reservations.apply(GROUP, ConsumedEvent(envelope.eventId, envelope.eventType, record.topic(), record.partition(), record.offset(),
            envelope.aggregateId, envelope.aggregateVersion), envelope.payload as TradeOrderPayload)
    }

    companion object {
        const val GROUP = "risk.trade.order-event"
    }
}
