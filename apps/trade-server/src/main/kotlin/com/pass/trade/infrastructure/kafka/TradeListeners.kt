package com.pass.trade.infrastructure.kafka

import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.ExecutionTopics
import com.pass.contracts.event.KillSwitchPayload
import com.pass.contracts.event.RiskTopics
import com.pass.support.kafka.EventReader
import com.pass.trade.application.ExecutionApplier
import com.pass.trade.application.KillSwitchMirror
import com.pass.trade.application.port.ConsumedEvent
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

/**
 * `broker.execution` (05 7-3), group `trade.broker.execution`, one record at a time from the beginning so no fill is
 * skipped. Unreadable records go to the DLQ at once, other failures retry then DLQ (TradeConfiguration).
 */
@Component
class ExecutionListener(private val reader: EventReader, private val applier: ExecutionApplier) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [ExecutionTopics.EXECUTION], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), ExecutionTopics.EXECUTION).envelope
        applier.apply(GROUP, ConsumedEvent(envelope.eventId, envelope.eventType, record.topic(), record.partition(), record.offset(),
            envelope.aggregateId, envelope.aggregateVersion), envelope.payload as BrokerExecutionPayload)
    }

    companion object {
        const val GROUP = "trade.broker.execution"
    }
}

/** `risk.kill-switch` (compacted) into memory, read from the beginning at every start (05 9-0 5번). */
@Component
class KillSwitchListener(private val reader: EventReader, private val mirror: KillSwitchMirror) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [RiskTopics.KILL_SWITCH], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val payload = reader.read(record.value(), RiskTopics.KILL_SWITCH).envelope.payload as KillSwitchPayload
        mirror.update(payload.scope, payload.version, payload.state == "ON")
    }

    companion object {
        const val GROUP = "trade.risk.kill-switch"
    }
}
