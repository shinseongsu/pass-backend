package com.pass.auth.presentation

import com.pass.auth.application.AuthSettings
import com.pass.auth.application.OperatorAuthService
import com.pass.auth.application.OperatorLogin
import com.pass.auth.application.OperatorView
import jakarta.servlet.http.HttpServletRequest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

data class OperatorLoginRequest(val loginId: String = "", val password: String = "", val otp: String = "")

data class OperatorSessionResponse(val operator: OperatorView, val sessionExpiresAt: Instant, val idleExpiresAt: Instant)

/**
 * Operator login for the admin screen (09-회원-가상계좌.md 16장). Its cookie `pass_admin_at` is sent only to
 * /admin/v1 paths, so customer pages never carry it.
 */
@RestController
@RequestMapping("/admin/v1/auth")
class OperatorAuthController(private val operators: OperatorAuthService, private val settings: AuthSettings, private val clock: Clock) {
    @PostMapping("/login")
    fun login(@RequestBody body: OperatorLoginRequest, request: HttpServletRequest): ResponseEntity<OperatorSessionResponse> =
        withCookie(operators.login(body.loginId, body.password, body.otp, request.client()))

    @GetMapping("/me")
    fun me(request: HttpServletRequest): OperatorSessionResponse = response(operators.current(request.cookie(COOKIE)))

    @PostMapping("/refresh")
    fun refresh(request: HttpServletRequest): ResponseEntity<OperatorSessionResponse> = withCookie(operators.refresh(request.cookie(COOKIE)))

    @PostMapping("/logout")
    fun logout(request: HttpServletRequest): ResponseEntity<Void> {
        operators.logout(request.cookie(COOKIE))
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookie("", Duration.ZERO)).build()
    }

    // The cookie lives until the session's 8-hour end; the token inside expires after 10 minutes and is refreshed
    // with /refresh. Without that, an operator would be logged out every 10 minutes. Idle time is kept in Redis.
    private fun withCookie(login: OperatorLogin): ResponseEntity<OperatorSessionResponse> {
        val maxAge = Duration.between(clock.instant(), login.session.absoluteExpiresAt).coerceAtLeast(Duration.ZERO)
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, cookie(login.access.value, maxAge))
            .header(HttpHeaders.CACHE_CONTROL, "no-store").body(response(login))
    }

    private fun response(login: OperatorLogin) = OperatorSessionResponse(login.operator, login.session.absoluteExpiresAt, login.idleUntil)

    private fun cookie(value: String, maxAge: Duration) = ResponseCookie.from(COOKIE, value).httpOnly(true)
        .secure(settings.cookie.secure).sameSite("Strict").path("/admin/v1").maxAge(maxAge).build().toString()

    private companion object {
        const val COOKIE = "pass_admin_at"
    }
}
