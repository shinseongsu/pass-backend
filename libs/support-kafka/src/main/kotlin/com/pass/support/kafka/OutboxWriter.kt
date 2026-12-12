package com.pass.support.kafka

import com.pass.contracts.event.EventEnvelope
import com.pass.core.UuidV7
import com.pass.support.logging.TraceIds
import java.sql.Timestamp
import java.time.Clock
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.json.JsonMapper

/**
 * Adds an event to the caller's `outbox` table in the caller's transaction (01-공통-인프라.md 8장), so the event exists
 * exactly when the business change does. Debezium (Connect ①) later moves the row to Kafka.
 * Plain JDBC on purpose: it joins the JPA transaction and needs no entity scanning in each server.
 */
class OutboxWriter(private val jdbc: JdbcClient, private val mapper: JsonMapper, private val producer: String, private val clock: Clock = Clock.systemUTC()) {
    /** A new envelope for [payload]. `traceId` comes from the current request (01 8장). */
    fun <P> envelope(eventType: String, aggregateId: String, aggregateVersion: Long, payload: P, occurredAt: Instant = clock.instant(),
                     environment: String? = null, schemaVersion: Int = 1): EventEnvelope<P> =
        EventEnvelope(UuidV7.next(occurredAt.toEpochMilli()).toString(), eventType, schemaVersion, aggregateId, aggregateVersion,
            occurredAt, producer, environment, TraceIds.current(), payload)

    fun append(topic: String, aggregateType: String, envelope: EventEnvelope<*>) {
        check(TransactionSynchronizationManager.isActualTransactionActive()) { "outbox rows must be written inside the business transaction" }
        require(envelope.aggregateId.length <= MAX_KEY) { "aggregateId is the Kafka key and must fit outbox.aggregate_id" }
        val now = Timestamp.from(clock.instant().truncatedTo(ChronoUnit.MICROS))
        jdbc.sql(
            """
            INSERT INTO outbox (id, aggregate_type, aggregate_id, topic, type, payload, trace_id, tracingspancontext, created_at, updated_at)
            VALUES (:id, :aggregateType, :aggregateId, :topic, :type, :payload, :traceId, :traceparent, :now, :now)
            """.trimIndent(),
        )
            .param("id", envelope.eventId).param("aggregateType", aggregateType).param("aggregateId", envelope.aggregateId)
            .param("topic", topic).param("type", envelope.eventType).param("payload", mapper.writeValueAsString(envelope))
            .param("traceId", envelope.traceId).param("traceparent", traceparent(envelope.traceId)).param("now", now)
            .update()
    }

    companion object {
        private const val MAX_KEY = 64
        private val SPAN_ID = Regex("[0-9a-f]{16}")

        /**
         * W3C `traceparent` for the row (column `tracingspancontext`), sent by Debezium as the Kafka header `traceparent`
         * (infra/cdc/outbox-connector.json) so the receiving listener's span continues this trace in Jaeger (01 11.2).
         * The parent is the span writing the row; without one (a scheduled job) a fresh span ID still keeps the trace ID.
         */
        fun traceparent(traceId: String?): String? {
            val trace = traceId?.takeIf { it.length == 32 } ?: return null
            val span = org.slf4j.MDC.get("spanId")?.takeIf { SPAN_ID.matches(it) && trace == org.slf4j.MDC.get("traceId") }
                ?: TraceIds.newId().take(16)
            return "00-$trace-$span-01"
        }
    }
}
