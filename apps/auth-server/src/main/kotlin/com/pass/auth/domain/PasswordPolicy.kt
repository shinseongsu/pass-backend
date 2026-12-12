package com.pass.auth.domain

/** New password rules (02-입구-인증-관리.md 6.2 비밀번호). Reuse of the current password is checked by the service. */
object PasswordPolicy {
    const val MIN_LENGTH = 12
    // Long enough for passphrases, short enough that hashing cannot be used to tie up the server.
    const val MAX_LENGTH = 128

    /** A reason code, or null when the password is acceptable. */
    fun violation(password: String, email: String?): String? = when {
        password.length < MIN_LENGTH -> "TOO_SHORT"
        password.length > MAX_LENGTH -> "TOO_LONG"
        password.isBlank() -> "BLANK"
        email != null && password.equals(email, ignoreCase = true) -> "SAME_AS_EMAIL"
        else -> null
    }
}
