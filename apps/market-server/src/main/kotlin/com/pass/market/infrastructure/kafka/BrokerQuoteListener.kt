package com.pass.market.infrastructure.kafka

import com.pass.contracts.event.BrokerQuotePayload
import com.pass.contracts.event.QuoteTopics
import com.pass.market.application.IncomingQuote
import com.pass.market.application.QuoteIngestService
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.UnreadableEvent
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener

/**
 * `broker.quote` consumer, group `market.broker.quote` (01 7.3 이름 규칙), batch mode so one poll keeps only the last value
 * per symbol (04 7.1). Unreadable messages go to `broker.quote.dlq` at once; quotes are never retried (01 7.4).
 * Starts from the latest offset: old quotes are worth nothing after a restart.
 */
class BrokerQuoteListener(private val reader: EventReader, private val ingest: QuoteIngestService, private val deadLetters: DeadLetters) {
    @Volatile var lastThreadVirtual: Boolean? = null
        private set

    @KafkaListener(id = GROUP, groupId = GROUP, topics = [QuoteTopics.BROKER_QUOTE], batch = "true",
        properties = ["auto.offset.reset=latest"])
    fun consume(records: List<ConsumerRecord<String, String?>>) {
        lastThreadVirtual = Thread.currentThread().isVirtual
        val batch = records.mapNotNull { record ->
            try {
                val read = reader.read(record.value(), QuoteTopics.BROKER_QUOTE)
                val envelope = read.envelope
                IncomingQuote(envelope.eventId, envelope.environment, envelope.occurredAt, envelope.payload as BrokerQuotePayload)
            } catch (failure: UnreadableEvent) {
                deadLetters.send(record, failure.reason)
                null
            }
        }
        ingest.ingest(batch)
    }

    companion object {
        const val GROUP = "market.broker.quote"
    }
}
