package com.pass.admin

import com.pass.admin.application.AdminLog
import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.AuditWriter
import com.pass.admin.application.CustomerReadService
import com.pass.admin.application.ReadAnswer
import com.pass.admin.application.ReadRequest
import com.pass.admin.application.port.AuditEvents
import com.pass.admin.application.port.AuditStore
import com.pass.admin.application.port.OperatorRoles
import com.pass.admin.application.port.OtpCheck
import com.pass.admin.application.port.TargetFailure
import com.pass.admin.domain.AuditChain
import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.AuditPhase
import com.pass.admin.domain.AuditResult
import com.pass.admin.domain.ChainedLine
import com.pass.admin.domain.ConditionMask
import com.pass.admin.domain.ReadKind
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import java.time.Clock
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.dao.DataAccessResourceFailureException

/** 고객 조회 (02 6.3.1): one READ line per lookup, no event, no line = nothing shown, OTP only for the full email. */
class CustomerReadServiceTests {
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
        override fun incomplete(before: Instant) = 0L
        override fun written(line: ChainedLine) { events += line }
    }

    private val audit = MemoryAudit()
    private val otp = OtpCheck { if (it != "123456") throw AdminRefusal.otpInvalid() }
    private var roles = setOf("ADMIN")
    private val service = CustomerReadService(AuditWriter(audit, audit), otp, OperatorRoles { roles }, AdminLog(), SimpleMeterRegistry(),
        Clock.systemUTC())
    private var calls = 0
    private val member = "01a2b0e0-0000-7000-8000-0000000000a1"

    private fun request(kind: ReadKind, reason: String = "고객 문의 1214-03", otp: String? = null) =
        ReadRequest(kind, "operator-1", "127.0.0.x", reason, member, mapOf("email" to ConditionMask.email("abcd@example.com")), otp)

    private val answer = { calls++; ReadAnswer(mapOf("members" to listOf(mapOf("userId" to member))), listOf(member, member), 1, true) }

    @Test
    fun `a lookup is one READ line with the reason, masked conditions and whom it was about, and no event`() {
        val body = service.read(request(ReadKind.MEMBER_SEARCH), answer)
        assertEquals(1, audit.lines.size)
        val line = audit.lines.single().line
        assertEquals(AuditPhase.READ, line.phase)
        assertEquals(AuditResult.SUCCEEDED, line.result)
        assertEquals("MEMBER_SEARCH", line.action)
        assertEquals("고객 문의 1214-03", line.reason)
        assertEquals(mapOf("email" to "ab***@example.com"), line.request)
        assertEquals(mapOf("count" to "1", "more" to "true", "subjects" to member), line.after)
        assertNull(line.stepUp)
        assertEquals(line.operationId, body["readId"])
        assertTrue(audit.events.isEmpty(), "READ lines are not sent to admin.audit")
        assertNull(AuditChain.firstBreak(audit.lines.asSequence()))
    }

    @Test
    fun `no reason, no line and no read`() {
        assertEquals("REASON_REQUIRED", assertFailsWith<AdminRefusal> { service.read(request(ReadKind.MEMBER_VIEW, reason = "  "), answer) }.code)
        assertEquals(0, audit.lines.size)
        assertEquals(0, calls)
    }

    @Test
    fun `the full email needs the OTP - missing is 428 without a line, wrong is one REJECTED line, right is marked OTP`() {
        assertEquals(428, assertFailsWith<AdminRefusal> { service.read(request(ReadKind.MEMBER_EMAIL_VIEW), answer) }.status)
        assertEquals(0, audit.lines.size)
        assertEquals(403, assertFailsWith<AdminRefusal> { service.read(request(ReadKind.MEMBER_EMAIL_VIEW, otp = "000000"), answer) }.status)
        assertEquals(listOf(AuditResult.REJECTED), audit.lines.map { it.line.result })
        assertEquals("STEP_UP_INVALID", audit.lines.single().line.errorCode)
        assertEquals(0, calls)
        service.read(request(ReadKind.MEMBER_EMAIL_VIEW, otp = "123456"), answer)
        assertEquals("OTP", audit.lines.last().line.stepUp)
        assertEquals(false, audit.lines.any { AuditChain.canonical(it.id, it.line).contains("123456") || it.line.request.toString().contains("000000") })
    }

    @Test
    fun `a failed read still leaves its one line, and a line that cannot be written means nothing is shown`() {
        val refusal = assertFailsWith<AdminRefusal> {
            service.read(request(ReadKind.LEDGER_VIEW)) { throw TargetFailure(TargetFailure.Kind.REJECTED, "broker-virtual-server", 404, "ACCOUNT_NOT_FOUND") }
        }
        assertEquals(404, refusal.status)
        assertEquals(AuditResult.REJECTED, audit.lines.single().line.result)
        assertEquals("ACCOUNT_NOT_FOUND", audit.lines.single().line.errorCode)
        audit.broken = true
        assertEquals("AUDIT_UNAVAILABLE", assertFailsWith<AdminRefusal> { service.read(request(ReadKind.ORDER_VIEW), answer) }.code)
        assertEquals(1, calls)
    }

    @Test
    fun `a role without the read is refused with a line and the target is never asked`() {
        roles = setOf("SUPPORT")
        assertEquals("READ_NOT_ALLOWED", assertFailsWith<AdminRefusal> { service.read(request(ReadKind.ACCOUNT_VIEW), answer) }.code)
        assertEquals(AuditResult.REJECTED, audit.lines.single().line.result)
        assertEquals(0, calls)
    }

    @Test
    fun `search emails are kept masked in the audit line`() {
        assertEquals("ab***@example.com", ConditionMask.email("abcd@example.com"))
        assertEquals("a***@x.io", ConditionMask.email("ab@x.io"))
        assertEquals("ki***", ConditionMask.email("kim.lee"))
    }
}
