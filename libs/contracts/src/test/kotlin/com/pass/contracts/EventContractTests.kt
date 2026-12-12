package com.pass.contracts

import com.pass.contracts.event.EventEnvelope
import com.pass.contracts.event.EventTypes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue

class EventContractTests {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()

    @Test
    fun `every example is registered and survives a round trip through its payload class`() {
        ContractExamples.events.forEach { (eventType, version) ->
            val example = ContractExamples.event(eventType, version)
            val tree = mapper.readTree(example)
            val type = assertNotNull(EventTypes.find(tree["eventType"].asString(), tree["schemaVersion"].asInt()), "$eventType is not registered")
            assertEquals(eventType, type.eventType)
            val raw = mapper.readValue<EventEnvelope<JsonNode>>(example)
            val payload: Any = mapper.treeToValue(raw.payload, type.payload)
            val typed = EventEnvelope(raw.eventId, raw.eventType, raw.schemaVersion, raw.aggregateId, raw.aggregateVersion, raw.occurredAt,
                raw.producer, raw.environment, raw.traceId, payload)
            assertEquals(tree, mapper.readTree(mapper.writeValueAsString(typed)), "$eventType changed on round trip")
        }
    }

    @Test
    fun `every payload class has at least one example`() {
        val covered = ContractExamples.events.mapNotNull { (type, version) -> EventTypes.find(type, version)?.payload }.toSet()
        assertEquals(EventTypes.all.map { it.payload }.toSet(), covered)
    }

    @Test
    fun `unknown pairs are not found and quotes are not versioned`() {
        assertNull(EventTypes.find("instrument.price-limit.upserted", 1))
        assertNull(EventTypes.find("market.quote.updated", 2))
        assertEquals(false, EventTypes.find("broker.quote.trade", 1)?.versioned)
        assertEquals(false, EventTypes.find("auth.security.login-failed", 1)?.versioned)
        assertEquals(true, EventTypes.find("instrument.fx.updated", 1)?.versioned)
    }
}
