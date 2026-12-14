package com.pass.auth.application

import com.pass.auth.application.port.LinkedProvider
import com.pass.auth.application.port.MemberCriteria
import com.pass.auth.application.port.MemberReads
import com.pass.auth.application.port.MemberRecord
import com.pass.auth.domain.EmailMask
import com.pass.auth.domain.UserStatus
import java.time.Clock
import java.time.Instant
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** One customer in the operators' list (02 6.3.1). The email is masked here; the full one is [AdminMemberQueries.email]. */
data class AdminMemberRow(
    val userId: String, val emailMasked: String?, val displayName: String, val status: String, val locked: Boolean,
    val joinedAt: String, val loginMethods: List<String>,
)

data class AdminMemberPage(val members: List<AdminMemberRow>, val nextCursor: String?)

data class AdminProviderView(val provider: String, val linkedAt: String, val lastLoginAt: String?)

data class AdminLoginView(val type: String, val occurredAt: String, val ipMasked: String?, val device: String?)

data class AdminMemberDetail(
    val userId: String, val emailMasked: String?, val emailVerified: Boolean, val displayName: String, val status: String,
    val locked: Boolean, val lockedUntil: String?, val lockLevel: Int, val joinedAt: String, val withdrawnAt: String?,
    val loginMethods: List<String>, val social: List<AdminProviderView>, val recentLogins: List<AdminLoginView>,
)

/**
 * 관리자 고객 조회 (02 6.3.1), called by admin-server only. Answers never hold a password hash, a token, a session ID or
 * the full email — except [email], which admin-server calls only after the operator's reason and OTP.
 */
@Service
class AdminMemberQueries(private val reads: MemberReads, private val clock: Clock) {
    @Transactional(readOnly = true)
    fun search(criteria: MemberCriteria): AdminMemberPage {
        val limit = criteria.limit.coerceIn(1, MAX_PAGE)
        val rows = reads.search(criteria.copy(limit = limit + 1))
        val page = rows.take(limit)
        val providers = reads.providers(page.map { it.userId }).groupBy { it.userId }
        val now = clock.instant()
        val members = page.map { row(it, providers[it.userId].orEmpty(), now) }
        return AdminMemberPage(members, if (rows.size > limit) page.last().userId else null)
    }

    @Transactional(readOnly = true)
    fun detail(userId: String): AdminMemberDetail {
        val member = reads.one(userId) ?: throw notFound()
        val providers = reads.providers(listOf(userId))
        val logins = reads.recentLogins(userId, LOGIN_TYPES, RECENT_LOGINS)
        val now = clock.instant()
        val base = row(member, providers, now)
        return AdminMemberDetail(member.userId, base.emailMasked, member.emailVerified, member.displayName, base.status, base.locked,
            member.lockedUntil?.toString(), member.lockLevel, base.joinedAt, member.withdrawnAt?.toString(), base.loginMethods,
            providers.map { AdminProviderView(it.provider.name, it.linkedAt.toString(), it.lastLoginAt?.toString()) },
            logins.map { AdminLoginView(it.type, it.occurredAt.toString(), it.ipMasked, it.device) })
    }

    /** The full address, for the one screen that asked with a reason and the OTP (admin-server checks both). */
    @Transactional(readOnly = true)
    fun email(userId: String): Map<String, String> {
        val member = reads.one(userId) ?: throw notFound()
        val email = member.loginEmail ?: member.contactEmail ?: throw AuthFailure(404, "EMAIL_NOT_FOUND", "이메일이 없는 회원이에요.")
        return mapOf("userId" to member.userId, "email" to email)
    }

    private fun row(member: MemberRecord, providers: List<LinkedProvider>, now: Instant): AdminMemberRow {
        val locked = member.status == UserStatus.LOCKED || member.lockedUntil?.isAfter(now) == true
        val methods = listOfNotNull(PASSWORD.takeIf { member.loginEmail != null }) + providers.map { it.provider.name }.sorted()
        return AdminMemberRow(member.userId, EmailMask.mask(member.loginEmail ?: member.contactEmail), member.displayName,
            member.status.name, locked, member.joinedAt.toString(), methods)
    }

    private fun notFound() = AuthFailure(404, "MEMBER_NOT_FOUND", "회원을 찾을 수 없어요.")

    private companion object {
        const val MAX_PAGE = 50
        const val RECENT_LOGINS = 10
        const val PASSWORD = "PASSWORD"
        val LOGIN_TYPES = listOf("LOGIN_SUCCEEDED", "LOGIN_FAILED", "ACCOUNT_LOCKED", "NEW_DEVICE_LOGIN", "NEW_NETWORK_LOGIN")
    }
}
