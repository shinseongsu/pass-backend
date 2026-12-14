package com.pass.admin

import com.pass.admin.domain.AdminAction
import com.pass.admin.domain.AuditChain
import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.AuditPhase
import com.pass.admin.domain.AuditResult
import com.pass.admin.domain.ChainedLine
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class AuditChainTests {
    private fun line(reason: String, request: Map<String, String>? = mapOf("scope" to "GLOBAL")) = AuditLine(
        "op-1", AuditPhase.REQUESTED, AdminAction.KILL_SWITCH_ON.name, "risk-server", "KILL_SWITCH", "operator-1", "GLOBAL", null, reason, request, null,
        AuditResult.REQUESTED, null, null, "127.0.0.x", "trace", Instant.parse("2026-12-13T05:00:01.123400Z"))

    @Test
    fun `the hash covers the stored target columns, and a line of an action the code no longer has still checks`() {
        val stored = chain(line("점검"))
        val changed = stored.single().copy(line = stored.single().line.copy(targetServer = "trade-server"))
        assertEquals(1L, AuditChain.firstBreak(sequenceOf(changed)))
        val gone = line("옛 조작").copy(action = "ROUTE_SWITCH", targetServer = "gateway", targetType = "ROUTE")
        assertNull(AuditChain.firstBreak(chain(gone).asSequence()))
    }

    private fun chain(vararg lines: AuditLine): List<ChainedLine> {
        var prev = AuditChain.GENESIS
        return lines.mapIndexed { index, line ->
            val id = index + 1L
            ChainedLine(id, line, prev, AuditChain.hash(id, prev, line)).also { prev = it.rowHash }
        }
    }

    @Test
    fun `the canonical text has sorted keys, string values and escapes quotes`() {
        val text = AuditChain.canonical(7, line("a \"b\"\n", mapOf("z" to "1", "a" to "2")))
        assertEquals(true, text.startsWith("{\"action\":\"KILL_SWITCH_ON\",\"actorOperatorId\":\"operator-1\",\"after\":null,"))
        assertEquals(true, text.contains("\"reason\":\"a \\\"b\\\"\\u000a\""))
        assertEquals(true, text.contains("\"request\":{\"a\":\"2\",\"z\":\"1\"}"))
        assertEquals(true, text.contains("\"occurredAt\":\"2026-12-13T05:00:01.123400Z\""))
        assertEquals(AuditChain.canonical(7, line("x", mapOf("a" to "2", "z" to "1"))), AuditChain.canonical(7, line("x", mapOf("z" to "1", "a" to "2"))))
    }

    @Test
    fun `an intact chain holds and any change, gap or swap is found at its line`() {
        val lines = chain(line("one"), line("two"), line("three"))
        assertNull(AuditChain.firstBreak(lines.asSequence()))
        val edited = lines.toMutableList().also { it[1] = it[1].copy(line = it[1].line.copy(reason = "TWO")) }
        assertEquals(2, AuditChain.firstBreak(edited.asSequence()))
        assertEquals(3, AuditChain.firstBreak(listOf(lines[0], lines[2]).asSequence()))
        assertEquals(2, AuditChain.firstBreak(listOf(lines[1], lines[0]).asSequence()))
        assertNotEquals(lines[0].rowHash, AuditChain.hash(1, AuditChain.GENESIS, line("one").copy(clientIpMasked = "10.0.0.x")))
    }
}
