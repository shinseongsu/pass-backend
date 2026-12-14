package com.pass.admin.presentation

import com.pass.admin.application.CustomerReadService
import com.pass.admin.application.ReadAnswer
import com.pass.admin.application.ReadRequest
import com.pass.admin.application.port.CustomerLookups
import com.pass.admin.domain.ConditionMask
import com.pass.admin.domain.ReadKind
import com.pass.admin.presentation.ReadRequests.fresh
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** In the body, not the address: an email fragment must not land in logs or traces (02 6.3.1). Dates are Seoul days. */
data class MemberSearchBody(
    val reason: String = "", val email: String? = null, val userId: String? = null, val joinedFrom: String? = null,
    val joinedTo: String? = null, val cursor: String? = null, val limit: Int? = null,
)

data class EmailRevealBody(val reason: String = "", val otp: String? = null)

/**
 * 회원 조회 (02 6.3.1): find members, one member's details, the full email (reason + OTP), their virtual accounts and one
 * account's ledger. Read-only; each call leaves one `READ` audit line with the reason and whom it was about.
 */
@RestController
class MemberReadController(private val reads: CustomerReadService, private val lookups: CustomerLookups) {
    @PostMapping("/admin/v1/members/search")
    fun search(@RequestBody body: MemberSearchBody, request: HttpServletRequest): Any {
        val email = ReadRequests.emailPart(body.email)
        val userId = ReadRequests.optionalId(body.userId)
        val (from, to) = ReadRequests.date(body.joinedFrom) to ReadRequests.date(body.joinedTo)
        val cursor = ReadRequests.optionalId(body.cursor)
        val limit = (body.limit ?: DEFAULT_MEMBERS).coerceIn(1, MAX_MEMBERS)
        val conditions = buildMap {
            email?.let { put("email", ConditionMask.email(it)) }; userId?.let { put("userId", it) }
            from?.let { put("joinedFrom", it.toString()) }; to?.let { put("joinedTo", it.toString()) }
            cursor?.let { put("cursor", it) }; put("limit", limit.toString())
        }
        val query = mapOf("email" to email, "userId" to userId, "joinedFrom" to from?.let(ReadRequests::start)?.toString(),
            "joinedTo" to to?.let(ReadRequests::end)?.toString(), "cursor" to cursor, "limit" to limit)
        return fresh(reads.read(read(request, ReadKind.MEMBER_SEARCH, body.reason, userId, conditions)) {
            val answer = lookups.searchMembers(query)
            val rows = ReadRequests.rows(answer, "members")
            ReadAnswer(answer, rows.mapNotNull { it["userId"] as? String }, rows.size, answer["nextCursor"] != null)
        })
    }

    @GetMapping("/admin/v1/members/{userId}")
    fun member(@PathVariable userId: String, @RequestParam(defaultValue = "") reason: String, request: HttpServletRequest): Any {
        val id = Operators.id(userId)
        return fresh(reads.read(read(request, ReadKind.MEMBER_VIEW, reason, id, emptyMap())) { ReadAnswer(lookups.member(id), listOf(id), 1) })
    }

    /** The full address once, after the reason and the operator's OTP; the screen keeps it on that page only. */
    @PostMapping("/admin/v1/members/{userId}/email")
    fun email(@PathVariable userId: String, @RequestBody body: EmailRevealBody, request: HttpServletRequest): Any {
        val id = Operators.id(userId)
        val ask = read(request, ReadKind.MEMBER_EMAIL_VIEW, body.reason, id, emptyMap()).copy(otp = body.otp)
        return fresh(reads.read(ask) { ReadAnswer(lookups.memberEmail(id), listOf(id), 1) })
    }

    @GetMapping("/admin/v1/members/{userId}/accounts")
    fun accounts(@PathVariable userId: String, @RequestParam(defaultValue = "") reason: String, request: HttpServletRequest): Any {
        val id = Operators.id(userId)
        return fresh(reads.read(read(request, ReadKind.ACCOUNT_VIEW, reason, id, emptyMap())) {
            val answer = lookups.accounts(id)
            ReadAnswer(answer, listOf(id), ReadRequests.rows(answer, "accounts").size)
        })
    }

    @GetMapping("/admin/v1/members/{userId}/accounts/{accountId}/ledger")
    fun ledger(
        @PathVariable userId: String, @PathVariable accountId: String, @RequestParam(defaultValue = "") reason: String,
        @RequestParam(required = false) from: String?, @RequestParam(required = false) to: String?,
        @RequestParam(required = false) type: String?, @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false) limit: Int?, request: HttpServletRequest,
    ): Any {
        val (member, account) = Operators.id(userId) to Operators.id(accountId)
        val (fromDay, toDay) = ReadRequests.date(from) to ReadRequests.date(to)
        val types = ReadRequests.types(type)
        val next = ReadRequests.ledgerCursor(cursor)
        val size = (limit ?: DEFAULT_LEDGER).coerceIn(1, MAX_LEDGER)
        val conditions = buildMap {
            put("accountId", account); fromDay?.let { put("from", it.toString()) }; toDay?.let { put("to", it.toString()) }
            types?.let { put("type", it) }; next?.let { put("cursor", it) }; put("limit", size.toString())
        }
        val query = mapOf("from" to fromDay?.let(ReadRequests::start)?.toString(), "to" to toDay?.let(ReadRequests::end)?.toString(),
            "type" to types, "cursor" to next, "limit" to size.toString())
        return fresh(reads.read(read(request, ReadKind.LEDGER_VIEW, reason, member, conditions)) {
            val answer = lookups.ledger(member, account, query)
            ReadAnswer(answer, listOf(member), ReadRequests.rows(answer, "lines").size, answer["nextCursor"] != null)
        })
    }

    private fun read(request: HttpServletRequest, kind: ReadKind, reason: String, target: String?, conditions: Map<String, String>): ReadRequest {
        val operator = Operators.of(request)
        return ReadRequest(kind, operator.id, operator.ipMasked, reason, target, conditions)
    }

    private companion object {
        const val DEFAULT_MEMBERS = 20
        const val MAX_MEMBERS = 50
        const val DEFAULT_LEDGER = 100
        const val MAX_LEDGER = 200
    }
}
