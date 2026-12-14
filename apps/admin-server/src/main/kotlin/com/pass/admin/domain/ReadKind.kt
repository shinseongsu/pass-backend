package com.pass.admin.domain

/**
 * 고객 조회 (02 6.3.1): each read the admin screen can do, the server that owns the data and what the audit line names.
 * [otp]: the operator types the OTP again first (only the full email). Every read leaves exactly one `READ` audit line.
 */
enum class ReadKind(val targetServer: String, val targetType: String, val otp: Boolean = false) {
    MEMBER_SEARCH("auth-server", "MEMBER"),
    MEMBER_VIEW("auth-server", "MEMBER"),
    MEMBER_EMAIL_VIEW("auth-server", "MEMBER", otp = true),
    ACCOUNT_VIEW("account-server", "ACCOUNT"),
    LEDGER_VIEW("broker-virtual-server", "LEDGER"),
    ORDER_SEARCH("trade-server", "ORDER"),
    ORDER_VIEW("trade-server", "ORDER"),
}

/**
 * Which operator role may do which read (개인정보의 안전성 확보조치 기준 제5조: 업무에 필요한 만큼). Today there is one role,
 * `ADMIN`, and it may do every read. A narrower role (예: 고객센터 — 회원·주문만) is one more entry here.
 */
object ReadPolicy {
    const val ADMIN = "ADMIN"
    private val byRole: Map<String, Set<ReadKind>> = mapOf(ADMIN to ReadKind.entries.toSet())

    fun allows(roles: Set<String>, kind: ReadKind): Boolean = roles.any { kind in byRole[it].orEmpty() }
}

/**
 * Search conditions as the audit line keeps them: an email fragment masked like the screen shows emails (`ab***`,
 * `ab***@example.com`), so the forever-kept audit table never holds a full address someone typed.
 */
object ConditionMask {
    fun email(part: String): String {
        val at = part.lastIndexOf('@')
        val local = if (at < 0) part else part.substring(0, at)
        val head = local.take(if (local.length <= 2) 1 else 2) + "***"
        return if (at < 0) head else head + part.substring(at)
    }
}
