package com.pass.auth.domain

/**
 * 이메일 가림 (02 6.3.1, 관리자 고객 조회): `abcd@example.com` → `ab***@example.com`. The part before `@` keeps two
 * characters (one when it has two or fewer), the domain stays — it tells operators which provider without saying who.
 * Something without `@` keeps its first two characters only.
 */
object EmailMask {
    private const val HIDDEN = "***"

    fun mask(email: String?): String? {
        val value = email?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val at = value.lastIndexOf('@')
        if (at < 0) return head(value) + HIDDEN
        return head(value.substring(0, at)) + HIDDEN + value.substring(at)
    }

    private fun head(local: String): String = local.take(if (local.length <= 2) 1 else 2)
}
