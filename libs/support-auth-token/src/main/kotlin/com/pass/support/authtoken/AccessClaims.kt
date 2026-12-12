package com.pass.support.authtoken

/** Issuer and audiences (02-입구-인증-관리.md 6.2, 09-회원-가상계좌.md 16장). */
object TokenAudience {
    const val ISSUER = "pass-auth"
    /** Customer tokens: accepted on the /api paths only. */
    const val USER = "pass-user"
    /** Operator tokens: accepted on the /admin/v1 paths only. */
    const val ADMIN = "pass-admin"
}

/** Claims of an access token. Times are epoch seconds. */
data class AccessClaims(
    val issuer: String,
    val audience: String,
    /** User ID (UUID v7). */
    val subject: String,
    val sessionId: String,
    val roles: List<String>,
    val issuedAt: Long,
    val expiresAt: Long,
    val tokenId: String,
    /** Until when orders are unlocked by step-up (`ord_until`); null when not unlocked. */
    val orderUntil: Long? = null,
)

sealed interface TokenCheck {
    data class Valid(val claims: AccessClaims) : TokenCheck

    /** Signature is fine but the token has expired: the screen should refresh. */
    data class Expired(val claims: AccessClaims) : TokenCheck

    /** Signed with a key ID this side does not know yet (e.g. right after key rotation). */
    data class UnknownKey(val keyId: String) : TokenCheck

    data class Invalid(val reason: String) : TokenCheck
}
