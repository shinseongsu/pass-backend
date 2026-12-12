package com.pass.support.kafka

import com.pass.contracts.event.EventEnvelope
import com.pass.contracts.event.EventTypes
import com.pass.core.UuidV7
import com.pass.support.logging.TraceIds
import com.pass.support.logging.field
import java.time.Clock
import java.time.Instant
import java.util.concurrent.atomic.AtomicLong
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.kafka.core.KafkaTemplate
import tools.jackson.databind.json.JsonMapper

/**
 * Sends events straight to Kafka, without an outbox: quotes and broker health (01 7.2 "직접"). A lost message is replaced
 * by the next one, so a failure is logged (at most once a minute per topic) and counted, never retried or thrown.
 * Refuses to send a `(eventType, schemaVersion)` that is not in [EventTypes] or belongs to another topic.
 */
class EventPublisher(
    private val kafka: KafkaTemplate<String, String>,
    private val mapper: JsonMapper,
    private val producer: String,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val log = LoggerFactory.getLogger("kafka.publish")
    private val lastFailureLog = java.util.concurrent.ConcurrentHashMap<String, Long>()
    val failures = AtomicLong()

    fun <P> envelope(eventType: String, aggregateId: String, aggregateVersion: Long, payload: P, environment: String?,
                     occurredAt: Instant = clock.instant(), schemaVersion: Int = 1): EventEnvelope<P> =
        EventEnvelope(UuidV7.next(occurredAt.toEpochMilli()).toString(), eventType, schemaVersion, aggregateId, aggregateVersion,
            occurredAt, producer, environment, currentTraceId(), payload)

    fun publish(topic: String, envelope: EventEnvelope<*>) {
        val type = EventTypes.find(envelope.eventType, envelope.schemaVersion)
        require(type != null && type.topic == topic) { "${envelope.eventType} v${envelope.schemaVersion} is not registered for $topic" }
        val json = mapper.writeValueAsString(envelope)
        try {
            kafka.send(topic, envelope.aggregateId, json).whenComplete { _, error -> if (error != null) failed(topic, error) }
        } catch (error: RuntimeException) {
            failed(topic, error)
        }
    }

    private fun failed(topic: String, error: Throwable) {
        failures.incrementAndGet()
        val now = clock.millis()
        val last = lastFailureLog[topic]
        if (last != null && now - last < 60_000) return
        lastFailureLog[topic] = now
        log.atWarn().field("event", "kafka.publish-failed").field("result", "failed").field("topic", topic)
            .field("errorClass", error.javaClass.simpleName).field("failures", failures.get()).log("kafka.publish-failed")
    }

    // Ticks have no request; only a real request's trace ID is copied, a new one is never made up.
    private fun currentTraceId(): String? = MDC.get(TraceIds.MDC_KEY)?.takeIf { it.matches(Regex("[0-9a-f]{32}")) && it.any { c -> c != '0' } }
}
