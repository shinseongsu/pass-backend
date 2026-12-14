package com.pass.contracts

import com.pass.contracts.event.EventTypes
import java.io.File
import java.lang.reflect.Modifier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import tools.jackson.databind.json.JsonMapper

/**
 * What the Iceberg sink (13단계, 08 4.2·8.2·8.4) may load into the lake. The connector file and the table script live
 * outside this module (`data/connect/analytics`, `infra/lake`); this test keeps them in line with the registered events.
 */
class AnalyticsLoadRulesTests {
    private val root = File("../..").canonicalFile
    private val sink = JsonMapper.builder().build().readTree(File(root, "data/connect/analytics/iceberg-sink-events.json"))
    private val topics = sink["topics"].asString().split(",")
    private val tables = sink["iceberg.tables"].asString().split(",")

    @Test
    fun `personal and security topics and raw broker quotes are never loaded`() {
        // auth.*: e-mail, IP, device. risk.kill-switch, instrument.updated: no analysis value. broker.quote: raw feed (08 4.2-1).
        val never = setOf("auth.security", "auth.user", "risk.kill-switch", "instrument.updated", "broker.quote")
        assertEquals(emptySet(), topics.toSet() intersect never)
    }

    @Test
    fun `every loaded topic exists and its registered payloads carry no personal or secret field`() {
        val declared = File(root, "infra/kafka/topics.yaml").readLines().mapNotNull { Regex("name: ([^,]+),").find(it)?.groupValues?.get(1) }
        // Formats not registered yet: corporate-action.applied (no sender yet), backfill (= broker.execution).
        val notRegisteredYet = setOf("corporate-action.applied", "broker.execution.backfill")
        topics.forEach { topic ->
            assertTrue(topic in declared, "$topic is not in topics.yaml")
            val payloads = EventTypes.all.filter { it.topic == topic }.map { it.payload }
            assertTrue(payloads.isNotEmpty() || topic in notRegisteredYet, "$topic has no registered payload")
            payloads.forEach { payload ->
                val bad = fieldNames(payload).filter { SENSITIVE.matches(it) && it !in NOT_SECRET }
                assertEquals(emptyList(), bad, "${payload.simpleName} on $topic")
            }
        }
    }

    @Test
    fun `each topic goes to exactly one bronze table and every table is created by the lake setup`() {
        val routes = tables.associateWith { Regex(sink["iceberg.table.$it.route-regex"].asString()) }
        topics.forEach { topic -> assertEquals(1, routes.values.count { it.matches(topic) }, "routes for $topic") }
        val created = File(root, "infra/lake/tables.sh").readLines().mapNotNull { Regex("^ev_table (\\S+) ").find(it)?.groupValues?.get(1) }
        assertEquals(tables.map { it.removePrefix("bronze.") }.toSet(), created.toSet())
    }

    private fun fieldNames(type: Class<*>, seen: MutableSet<Class<*>> = mutableSetOf()): List<String> {
        if (!type.name.startsWith("com.pass.") || !seen.add(type)) return emptyList()
        return type.declaredFields.filterNot { Modifier.isStatic(it.modifiers) }.flatMap { field ->
            listOf(field.name) + fieldNames(field.type, seen)
        }
    }

    private companion object {
        /** A time, not the token: broker.health tells when the broker token runs out. */
        val NOT_SECRET = setOf("tokenExpiresAt")
        val SENSITIVE = Regex("(?i).*(email|phone|ipaddress|useragent|password|secret|token|appkey|accountno|accountnumber|cano).*|ip")
    }
}
