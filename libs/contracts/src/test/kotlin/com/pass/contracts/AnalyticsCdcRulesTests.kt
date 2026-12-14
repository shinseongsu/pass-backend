package com.pass.contracts

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * What the CDC sources of Connect ② may copy into the lake (14단계, 08 4.2·4.2-2·8.2·8.4). The connector files live in
 * `data/connect/analytics`; the table shapes come from each server's Flyway scripts, so a new column with a personal or
 * secret name fails here until the connector leaves it out.
 */
class AnalyticsCdcRulesTests {
    private val root = File("../..").canonicalFile
    private val mapper = JsonMapper.builder().build()
    private fun connector(name: String) = mapper.readTree(File(root, "data/connect/analytics/$name.json"))
    private fun JsonNode.list(key: String) = this[key].asString().split(",").map { it.trim() }

    private val mysql = connector("cdc-mysql")
    private val vitess = connector("cdc-vitess-account")
    private val sinks = listOf(connector("iceberg-sink-cdc"), connector("iceberg-sink-cdc-account"))
    private val captured = mysql.list("table.include.list") + vitess.list("table.include.list")

    @Test
    fun `personal, key-holding and bookkeeping tables are never captured`() {
        // auth: e-mail, phone, login IP and devices (4.2-2). broker_kis·broker_kiwoom: key and token state (4.2).
        // insight·notification·admin: not needed by the marts (admin already arrives as the admin.audit event).
        val schemas = captured.map { it.substringBefore('.') }.toSet()
        assertEquals(emptySet(), schemas intersect setOf("auth", "broker_kis", "broker_kiwoom", "insight", "notification", "admin"))
        val tables = captured.map { it.substringAfter('.') }
        assertEquals(emptyList(), tables.filter { it == "outbox" || it.startsWith("processed_") || it == "flyway_schema_history" })
        assertEquals(mysql.list("database.include.list").toSet(), (mysql.list("table.include.list").map { it.substringBefore('.') }).toSet())
        assertTrue(vitess.list("table.include.list").all { it.startsWith("account.") }, "the Vitess connector reads the keyspace account only")
    }

    @Test
    fun `every captured column with a personal or secret name is left out by the connector`() {
        captured.forEach { table ->
            val excluded = if (table.startsWith("account.")) vitess else mysql
            val patterns = excluded.list("column.exclude.list").map(::Regex)
            val columns = columnsOf(table)
            assertTrue(columns.isNotEmpty(), "no Flyway CREATE TABLE found for $table")
            val leaking = columns.filter { SENSITIVE.matches(it) }.filterNot { column -> patterns.any { it.matches("$table.$column") } }
            assertEquals(emptyList(), leaking, "columns of $table that would reach the lake")
        }
    }

    @Test
    fun `each captured table goes to exactly one CDC sink and the sinks read nothing else`() {
        captured.forEach { table ->
            val topic = "cdc.$table"
            assertEquals(1, sinks.count { Regex(it["topics.regex"].asString()).matches(topic) }, "sinks for $topic")
        }
        listOf("cdc.auth.app_user", "cdc.broker_kis.token", "outbox.trade.outbox", "auth.security").forEach { topic ->
            assertTrue(sinks.none { Regex(it["topics.regex"].asString()).matches(topic) }, "$topic must not be loaded")
        }
        sinks.forEach { sink ->
            assertEquals("org.apache.iceberg.connect.transforms.DebeziumTransform", sink["transforms.debezium.type"].asString())
            assertTrue(sink["transforms.debezium.cdc.target.pattern"].asString().startsWith("bronze.cdc_"), "CDC lands in bronze only")
        }
    }

    /** Column names of `schema.table` after all of its server's Flyway scripts (CREATE TABLE, then ADD COLUMN). */
    private fun columnsOf(qualified: String): List<String> {
        val (schema, table) = qualified.split('.')
        val dir = File(root, "apps/${schema.replace('_', '-')}-server/src/main/resources/db/migration")
        val scripts = dir.listFiles { f -> f.name.endsWith(".sql") }.orEmpty()
            .sortedBy { it.name.substringAfter('V').substringBefore("__").toInt() }
        val sql = scripts.joinToString("\n") { file -> file.readLines().joinToString("\n") { it.substringBefore("--") } }
        val name = "(?:`?$schema`?\\.)?`?$table`?"
        val columns = mutableListOf<String>()
        sql.split(';').forEach { statement ->
            Regex("(?is)CREATE\\s+TABLE\\s+(?:IF\\s+NOT\\s+EXISTS\\s+)?$name\\s*\\((.*)\\)").find(statement)?.let { match ->
                match.groupValues[1].lines().mapNotNull { COLUMN.find(it)?.groupValues?.get(1) }
                    .filterNot { it.uppercase() in KEYWORDS }.forEach(columns::add)
            }
            if (Regex("(?is)ALTER\\s+TABLE\\s+$name\\s").containsMatchIn(statement)) {
                Regex("(?i)ADD\\s+COLUMN\\s+`?(\\w+)`?").findAll(statement).forEach { columns += it.groupValues[1] }
            }
        }
        return columns.map { it.lowercase() }.distinct()
    }

    private companion object {
        val COLUMN = Regex("^\\s*`?([A-Za-z_][A-Za-z0-9_]*)`?\\s+[A-Za-z]")
        val KEYWORDS = setOf("PRIMARY", "KEY", "UNIQUE", "INDEX", "CONSTRAINT", "FOREIGN", "CHECK", "FULLTEXT")
        val SENSITIVE = Regex("(?i).*(email|phone|ip_address|user_agent|password|secret|token|app_key|account_no|account_number|cano|acnt).*")
    }
}
