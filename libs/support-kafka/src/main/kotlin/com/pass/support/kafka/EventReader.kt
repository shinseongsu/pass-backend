package com.pass.support.kafka

import com.pass.contracts.event.EventEnvelope
import com.pass.contracts.event.EventType
import com.pass.contracts.event.EventTypes
import java.time.Instant
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** A message that can never be processed (01 7.4 "바로 DLQ"): not an envelope, unknown type or version, wrong payload. */
class UnreadableEvent(val reason: String) : RuntimeException(reason, null, false, false)

/** A read envelope with its registered kind. */
class ReadEvent(val type: EventType, val envelope: EventEnvelope<Any>)

/**
 * Reads one Kafka value into an envelope whose payload is the class registered for `(eventType, schemaVersion)`.
 * Unknown fields are ignored (선택 필드 추가는 버전 그대로, 01 3.5). Never puts the message text into the exception.
 */
class EventReader(private val mapper: JsonMapper) {
    fun read(value: String?, expectedTopic: String): ReadEvent {
        val tree: JsonNode = try { mapper.readTree(value ?: "") } catch (_: RuntimeException) { throw UnreadableEvent("NOT_JSON") }
        if (tree == null || !tree.isObject) throw UnreadableEvent("NOT_AN_ENVELOPE")
        fun text(name: String): String? = tree.get(name)?.takeIf { it.isString }?.asString()
        val type = EventTypes.find(text("eventType"), tree.get("schemaVersion")?.takeIf { it.isInt }?.asInt())
            ?: throw UnreadableEvent("UNKNOWN_EVENT_TYPE")
        if (type.topic != expectedTopic) throw UnreadableEvent("WRONG_TOPIC")
        return try {
            val payload: Any = mapper.treeToValue(tree.get("payload") ?: throw UnreadableEvent("NO_PAYLOAD"), type.payload)
            ReadEvent(type, EventEnvelope(
                text("eventId") ?: throw UnreadableEvent("NO_EVENT_ID"), type.eventType, type.schemaVersion,
                text("aggregateId") ?: throw UnreadableEvent("NO_AGGREGATE_ID"), tree.get("aggregateVersion")?.asLong() ?: 0,
                Instant.parse(text("occurredAt") ?: throw UnreadableEvent("NO_OCCURRED_AT")), text("producer") ?: "",
                text("environment"), text("traceId"), payload,
            ))
        } catch (failure: UnreadableEvent) {
            throw failure
        } catch (_: RuntimeException) {
            throw UnreadableEvent("PAYLOAD_INVALID")
        }
    }
}
