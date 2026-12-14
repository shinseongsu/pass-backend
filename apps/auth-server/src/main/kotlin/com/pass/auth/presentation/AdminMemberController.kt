package com.pass.auth.presentation

import com.pass.auth.application.AdminMemberDetail
import com.pass.auth.application.AdminMemberPage
import com.pass.auth.application.AdminMemberQueries
import com.pass.auth.application.AuthFailure
import com.pass.auth.application.port.MemberCriteria
import com.pass.contracts.internal.InternalProblem
import com.pass.support.internalapi.InternalProblems
import java.time.Instant
import java.time.format.DateTimeParseException
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** Search conditions in the body, never in the address: an email fragment must not land in access logs or traces (02 6.3.1). */
data class MemberSearchRequest(
    val email: String? = null, val userId: String? = null, val joinedFrom: String? = null, val joinedTo: String? = null,
    val cursor: String? = null, val limit: Int = 20,
)

/**
 * 관리자 고객 조회 (02 6.3.1): admin-server only (allow list `/internal/v1/admin/members/` 아래). The signed user is the operator;
 * the customer is the one named in the path or body. Read-only, every answer `no-store`.
 */
@RestController
class AdminMemberController(private val queries: AdminMemberQueries) {
    @PostMapping("/internal/v1/admin/members/search")
    fun search(@RequestBody body: MemberSearchRequest): ResponseEntity<AdminMemberPage> {
        val email = body.email?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }
            ?.also { if (!EMAIL_PART.matches(it)) throw AuthFailure.badRequest("EMAIL_INVALID", "이메일 검색어를 확인해 주세요.") }
        val criteria = MemberCriteria(email, body.userId?.takeIf { it.isNotBlank() }?.let(::uuid), instant(body.joinedFrom),
            instant(body.joinedTo), body.cursor?.takeIf { it.isNotBlank() }?.let(::uuid), body.limit)
        return fresh(queries.search(criteria))
    }

    @GetMapping("/internal/v1/admin/members/{userId}")
    fun detail(@PathVariable userId: String): ResponseEntity<AdminMemberDetail> = fresh(queries.detail(uuid(userId)))

    @GetMapping("/internal/v1/admin/members/{userId}/email")
    fun email(@PathVariable userId: String): ResponseEntity<Map<String, String>> = fresh(queries.email(uuid(userId)))

    /** Internal callers read `{code}` from the shared internal error body (InternalProblem), not the screen's. */
    @ExceptionHandler(AuthFailure::class)
    fun refused(failure: AuthFailure): ResponseEntity<InternalProblem> = InternalProblems.response(failure.status, failure.code)

    private fun <T : Any> fresh(body: T): ResponseEntity<T> = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)

    private fun uuid(value: String): String =
        value.takeIf(UUID::matches) ?: throw AuthFailure.badRequest("ID_INVALID", "회원 ID를 확인해 주세요.")

    private fun instant(value: String?): Instant? = value?.takeIf { it.isNotBlank() }?.let {
        try { Instant.parse(it) } catch (_: DateTimeParseException) { throw AuthFailure.badRequest("DATE_INVALID", "날짜를 확인해 주세요.") }
    }

    private companion object {
        val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        // Letters, digits and the characters an address may have; 2 to 254 so one letter never lists everyone.
        val EMAIL_PART = Regex("^[a-z0-9._+@-]{2,254}$")
    }
}
