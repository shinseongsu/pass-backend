package com.pass.admin

import com.pass.admin.application.AdminCommand
import com.pass.admin.application.AdminCommandService
import com.pass.admin.application.AdminLog
import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.AuditWriter
import com.pass.admin.application.port.AuditEvents
import com.pass.admin.application.port.AuditStore
import com.pass.admin.application.port.OtpCheck
import com.pass.admin.application.port.TargetFailure
import com.pass.admin.domain.AdminAction
import com.pass.admin.domain.AuditChain
import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.AuditResult
import com.pass.admin.domain.ChainedLine
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.time.Clock
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import org.springframework.dao.DataAccessResourceFailureException

class AdminCommandServiceTests {
    private class MemoryAudit(var broken: Boolean = false) : AuditStore, AuditEvents {
        val lines = mutableListOf<ChainedLine>()
        val events = mutableListOf<ChainedLine>()
        override fun append(line: AuditLine): ChainedLine {
            if (broken) throw DataAccessResourceFailureException("down")
            val prev = lines.lastOrNull()?.rowHash ?: AuditChain.GENESIS
            val id = lines.size + 1L
            return ChainedLine(id, line, prev, AuditChain.hash(id, prev, line)).also(lines::add)
        }
        override fun recent(from: Instant?, to: Instant?, action: String?, limit: Int) = lines.reversed()
        override fun inOrder() = lines.asSequence()
        override fun head() = (lines.lastOrNull()?.id ?: 0L) to (lines.lastOrNull()?.rowHash ?: AuditChain.GENESIS)
        override fun incomplete(before: Instant) = lines.count { r -> r.line.phase.name == "REQUESTED" && r.line.occurredAt < before &&
            lines.none { it.line.operationId == r.line.operationId && it.line.phase.name == "COMPLETED" } }.toLong()
        override fun written(line: ChainedLine) { events += line }
    }

    private val audit = MemoryAudit()
    private val otp = OtpCheck { if (it != "123456") throw AdminRefusal.otpInvalid() }
    private val service = AdminCommandService(AuditWriter(audit, audit), otp, AdminLog(), SimpleMeterRegistry(), Clock.systemUTC())
    private var calls = 0

    private fun command(action: AdminAction, otp: String? = null, reason: String = "점검") =
        AdminCommand(action, "operator-1", "127.0.0.x", reason, "GLOBAL", null, mapOf("scope" to "GLOBAL"), otp)

    @Test
    fun `an action leaves REQUESTED then COMPLETED with a summary of the answer and one event each`() {
        val outcome = service.run(command(AdminAction.KILL_SWITCH_ON)) { calls++; mapOf("on" to true, "version" to 4, "switches" to listOf(1)) }
        assertEquals(AuditResult.SUCCEEDED, outcome.result)
        assertEquals(listOf("REQUESTED", "COMPLETED"), audit.lines.map { it.line.phase.name })
        assertEquals(mapOf("on" to "true", "version" to "4"), audit.lines[1].line.after)
        assertEquals(2, audit.events.size)
        assertNull(AuditChain.firstBreak(audit.lines.asSequence()))
        assertEquals(1, calls)
    }

    @Test
    fun `a risky action without OTP is refused before anything is written or called`() {
        val refusal = assertFailsWith<AdminRefusal> { service.run(command(AdminAction.KILL_SWITCH_OFF)) { calls++; emptyMap() } }
        assertEquals(428, refusal.status)
        assertEquals(0, audit.lines.size)
        assertEquals(0, calls)
    }

    @Test
    fun `a wrong OTP is two lines ending REJECTED and the target is never called, and the OTP is never stored`() {
        val refusal = assertFailsWith<AdminRefusal> { service.run(command(AdminAction.KILL_SWITCH_OFF, "000000")) { calls++; emptyMap() } }
        assertEquals("STEP_UP_INVALID", refusal.code)
        assertEquals(listOf(AuditResult.REQUESTED, AuditResult.REJECTED), audit.lines.map { it.line.result })
        assertEquals(0, calls)
        assertEquals(false, audit.lines.any { AuditChain.canonical(it.id, it.line).contains("000000") })
        service.run(command(AdminAction.KILL_SWITCH_OFF, "123456")) { calls++; mapOf("on" to false) }
        assertEquals("OTP", audit.lines.last().line.stepUp)
        assertEquals(1, calls)
    }

    @Test
    fun `target refusals, failures and silence are recorded as they are and never repeated`() {
        val cases = listOf(TargetFailure.Kind.REJECTED to (409 to AuditResult.REJECTED), TargetFailure.Kind.FAILED to (502 to AuditResult.FAILED),
            TargetFailure.Kind.UNKNOWN to (504 to AuditResult.UNKNOWN), TargetFailure.Kind.NOT_SENT to (503 to AuditResult.FAILED))
        cases.forEach { (kind, expected) ->
            val refusal = assertFailsWith<AdminRefusal> {
                service.run(command(AdminAction.KILL_SWITCH_ON)) { calls++; throw TargetFailure(kind, "risk-server", 409, "VERSION_CHANGED") }
            }
            assertEquals(expected.first, refusal.status)
            assertEquals(expected.second, audit.lines.last().line.result)
        }
        assertEquals(cases.size, calls)
    }

    @Test
    fun `an unexpected error from the target or the OTP check still closes the pair, and an open pair is counted`() {
        assertFailsWith<IllegalStateException> { service.run(command(AdminAction.KILL_SWITCH_ON)) { calls++; error("unreadable body") } }
        assertEquals(listOf(AuditResult.REQUESTED, AuditResult.UNKNOWN), audit.lines.map { it.line.result })
        assertEquals("INTERNAL_ERROR", audit.lines.last().line.errorCode)
        val brokenOtp = AdminCommandService(AuditWriter(audit, audit), OtpCheck { throw IllegalArgumentException("bad json") }, AdminLog(),
            SimpleMeterRegistry(), Clock.systemUTC())
        assertEquals(503, assertFailsWith<AdminRefusal> { brokenOtp.run(command(AdminAction.KILL_SWITCH_OFF, "123456")) { calls++; emptyMap() } }.status)
        assertEquals(AuditResult.FAILED, audit.lines.last().line.result)
        assertEquals(1, calls)
        // A REQUESTED line whose server stopped before COMPLETED: found by the daily check.
        audit.append(audit.lines.first().line.copy(operationId = "op-open", occurredAt = Instant.now().minusSeconds(3600)))
        val check = com.pass.admin.application.AuditChainService(audit, AdminLog(), Clock.systemUTC(), SimpleMeterRegistry()).check()
        assertEquals(1, check.incomplete)
    }

    @Test
    fun `no audit line means no action, and a reason is required`() {
        assertEquals(400, assertFailsWith<AdminRefusal> { service.run(command(AdminAction.KILL_SWITCH_ON, reason = " ")) { calls++; emptyMap() } }.status)
        audit.broken = true
        assertEquals(503, assertFailsWith<AdminRefusal> { service.run(command(AdminAction.KILL_SWITCH_ON)) { calls++; emptyMap() } }.status)
        assertEquals(0, calls)
    }
}
