package com.pass.auth.application

import java.time.Instant

/**
 * An expected refusal with its HTTP status and code (02-입구-인증-관리.md 6.2). The message is shown to the user,
 * so it is plain Korean and never says whether an account exists.
 */
class AuthFailure(
    val status: Int,
    val code: String,
    override val message: String,
    val lockedUntil: Instant? = null,
    val retryAfterSeconds: Long? = null,
) : RuntimeException(message, null, false, false) {
    companion object {
        fun invalidCredentials() = AuthFailure(401, "INVALID_CREDENTIALS", "이메일 또는 비밀번호가 맞지 않습니다.")
        fun locked(until: Instant) = AuthFailure(423, "ACCOUNT_LOCKED", "로그인 실패가 많아 잠시 잠겼습니다.", lockedUntil = until)
        fun rateLimited(seconds: Long) = AuthFailure(429, "RATE_LIMITED", "요청이 많습니다. 잠시 후 다시 시도해 주세요.", retryAfterSeconds = seconds)
        fun emailNotVerified() = AuthFailure(403, "EMAIL_NOT_VERIFIED", "이메일 확인을 마친 뒤 로그인할 수 있습니다.")
        fun tokenInvalid() = AuthFailure(400, "TOKEN_INVALID", "링크가 만료되었거나 이미 사용되었습니다.")
        fun passwordPolicy(reason: String) = AuthFailure(400, "PASSWORD_POLICY", passwordMessage(reason))
        fun badRequest(code: String, message: String) = AuthFailure(400, code, message)
        fun unauthenticated() = AuthFailure(401, "UNAUTHENTICATED", "로그인이 필요합니다.")
        fun refreshInvalid() = AuthFailure(401, "REFRESH_INVALID", "로그인이 만료되었습니다. 다시 로그인해 주세요.")
        fun sessionRevoked() = AuthFailure(401, "SESSION_REVOKED", "보안을 위해 로그아웃되었습니다. 다시 로그인해 주세요.")
        fun notInvited() = AuthFailure(403, "SIGNUP_NOT_INVITED", "초대받은 메일 주소로만 가입할 수 있어요.")
        fun unavailable() = AuthFailure(503, "AUTH_UNAVAILABLE", "로그인 서비스를 잠시 사용할 수 없습니다.")

        private fun passwordMessage(reason: String) = when (reason) {
            "TOO_SHORT" -> "비밀번호는 12자 이상이어야 합니다."
            "TOO_LONG" -> "비밀번호는 128자 이하여야 합니다."
            "SAME_AS_CURRENT" -> "지금 쓰는 비밀번호와 다른 비밀번호를 입력해 주세요."
            "SAME_AS_EMAIL" -> "이메일과 다른 비밀번호를 입력해 주세요."
            else -> "사용할 수 없는 비밀번호입니다."
        }
    }
}
