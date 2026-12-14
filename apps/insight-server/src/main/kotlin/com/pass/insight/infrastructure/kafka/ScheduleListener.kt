package com.pass.insight.infrastructure.kafka

import com.pass.contracts.event.CorporateActionSchedulePayload
import com.pass.contracts.event.CorporateActionTopics
import com.pass.insight.application.InsightViews
import com.pass.support.kafka.EventReader
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

/**
 * `corporate-action.schedule` → `(:CorporateAction)-[:FOR]->(:Stock)` (07 C7). Own group from the earliest offset: MERGE
 * with the version check makes a second reading change nothing. Unreadable or failing three times → `.dlq` (configuration).
 */
@Component
class ScheduleListener(private val reader: EventReader, private val views: InsightViews) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [CorporateActionTopics.SCHEDULE], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), CorporateActionTopics.SCHEDULE).envelope
        views.onSchedule(envelope.payload as CorporateActionSchedulePayload, envelope.aggregateVersion)
    }

    companion object {
        const val GROUP = "insight.corporate-action.schedule"
    }
}
