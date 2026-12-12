package com.pass.auth.presentation

import com.pass.auth.application.AuthSettings
import java.time.Duration
import java.time.Instant
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.stereotype.Component

/** Login cookies (02-입구-인증-관리.md 6.2 쿠키). All HttpOnly + SameSite=Strict; Secure from settings. */
@Component
class AuthCookies(private val settings: AuthSettings) {
    fun access(value: String, expiresAt: Instant, now: Instant) =
        cookie(ACCESS, value, "/", Duration.between(now, expiresAt).coerceAtLeast(Duration.ZERO))

    fun refresh(value: String, sessionEndsAt: Instant, now: Instant) =
        cookie(REFRESH, value, AUTH_PATH, minOf(settings.session.refreshTtl, Duration.between(now, sessionEndsAt)).coerceAtLeast(Duration.ZERO))

    fun device(value: String) = cookie(DEVICE, value, AUTH_PATH, DEVICE_TTL)

    /** A first social login waiting for the terms (10 minutes, only the auth paths see it). */
    fun signUp(value: String) = cookie(SIGNUP, value, AUTH_PATH, Duration.ofMinutes(10))

    fun signUpCleared() = cookie(SIGNUP, "", AUTH_PATH, Duration.ZERO)

    fun session(opened: com.pass.auth.application.OpenedSession, now: Instant): List<String> = listOfNotNull(
        access(opened.access.value, opened.access.expiresAt, now),
        opened.refreshToken?.let { refresh(it, opened.session.absoluteExpiresAt, now) },
    )

    /** Expires the session cookies. The device cookie stays so the next login is not reported as a new device. */
    fun cleared(): List<String> = listOf(cookie(ACCESS, "", "/", Duration.ZERO), cookie(REFRESH, "", AUTH_PATH, Duration.ZERO))

    private fun cookie(name: String, value: String, path: String, maxAge: Duration): String =
        ResponseCookie.from(name, value).httpOnly(true).secure(settings.cookie.secure).sameSite("Strict")
            .path(path).maxAge(maxAge).build().toString()

    companion object {
        const val ACCESS = "pass_at"
        const val REFRESH = "pass_rt"
        const val DEVICE = "pass_did"
        const val SIGNUP = "pass_signup"
        const val AUTH_PATH = "/api/v1/auth"
        val DEVICE_TTL: Duration = Duration.ofDays(365)
        const val SET_COOKIE = HttpHeaders.SET_COOKIE
    }
}
