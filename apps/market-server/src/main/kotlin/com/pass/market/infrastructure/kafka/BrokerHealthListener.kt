package com.pass.market.infrastructure.kafka

import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.QuoteTopics
import com.pass.market.domain.FeedHealthBook
import com.pass.market.domain.FeedState
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.UnreadableEvent
import java.time.Clock
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener

/**
 * `broker.health` consumer, group `market.broker.health` (결정 B9), from the latest offset: brokers repeat their state every
 * minute, so nothing old is needed. Keeps the newest state per key in memory for `GET /api/v1/market/health`.
 */
class BrokerHealthListener(private val reader: EventReader, private val book: FeedHealthBook, private val deadLetters: DeadLetters,
                           private val clock: Clock) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [QuoteTopics.BROKER_HEALTH], properties = ["auto.offset.reset=latest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = try {
            reader.read(record.value(), QuoteTopics.BROKER_HEALTH).envelope
        } catch (failure: UnreadableEvent) {
            deadLetters.send(record, failure.reason)
            return
        }
        val p = envelope.payload as BrokerHealthPayload
        book.record(envelope.aggregateId, FeedState(p.broker, p.environment, p.component, p.status, p.since, envelope.aggregateVersion,
            clock.instant()))
    }

    companion object {
        const val GROUP = "market.broker.health"
    }
}
