package com.pass.auth.presentation

import com.pass.auth.application.LoginCommand
import com.pass.auth.application.LoginService
import com.pass.auth.application.OpenedSession
import com.pass.auth.application.PasswordService
import com.pass.auth.application.Principal
import com.pass.auth.application.ProfileService
import com.pass.auth.application.SessionService
import com.pass.auth.application.SignUpCommand
import com.pass.auth.application.SignUpService
import com.pass.auth.application.TermsCatalog
import jakarta.servlet.http.HttpServletRequest
import java.time.Clock
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Customer sign-up and login through the gateway (02-입구-인증-관리.md 6.2, 09-회원-가상계좌.md 6.1). */
@RestController
@RequestMapping("/api/v1/auth")
class AuthController(
    private val signUp: SignUpService,
    private val login: LoginService,
    private val sessions: SessionService,
    private val passwords: PasswordService,
    private val profiles: ProfileService,
    private val terms: TermsCatalog,
    private val stepUps: com.pass.auth.application.StepUpService,
    private val cookies: AuthCookies,
    private val clock: Clock,
) {
    @GetMapping("/terms")
    fun terms(): List<TermsResponse> = terms.documents.map { TermsResponse(it.code, it.version, it.title, it.required) }

    @PostMapping("/signup")
    fun signUp(@RequestBody body: SignUpRequest, request: HttpServletRequest): ResponseEntity<AcceptedResponse> {
        signUp.signUp(SignUpCommand(body.email, body.password, body.displayName, body.agreements), request.client())
        return accepted()
    }

    @PostMapping("/email/verify")
    fun verify(@RequestBody body: TokenRequest): AcceptedResponse {
        signUp.confirmEmail(body.token)
        return AcceptedResponse("VERIFIED")
    }

    @PostMapping("/email/verify-request")
    fun resend(@RequestBody body: EmailRequest): ResponseEntity<AcceptedResponse> {
        signUp.resendConfirmation(body.email)
        return accepted()
    }

    @PostMapping("/login")
    fun login(@RequestBody body: LoginRequest, request: HttpServletRequest): ResponseEntity<LoginResponse> {
        val result = login.login(LoginCommand(body.email, body.password, request.cookie(AuthCookies.DEVICE)), request.client())
        val headers = sessionCookies(result.opened) + cookies.device(result.device.deviceKey)
        val user = profiles.view(result.user.id)
        return ok(headers, LoginResponse(user, result.opened.session.absoluteExpiresAt, result.opened.access.expiresAt, result.device.isNew))
    }

    @PostMapping("/refresh")
    fun refresh(request: HttpServletRequest): ResponseEntity<RefreshResponse> {
        val opened = sessions.refresh(request.cookie(AuthCookies.REFRESH))
        return ok(sessionCookies(opened), RefreshResponse(opened.access.expiresAt, opened.session.absoluteExpiresAt))
    }

    @PostMapping("/logout")
    fun logout(request: HttpServletRequest): ResponseEntity<Void> {
        sessions.logout(request.cookie(AuthCookies.REFRESH), request.cookie(AuthCookies.ACCESS))
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, *cookies.cleared().toTypedArray()).build()
    }

    @PostMapping("/logout-all")
    fun logoutAll(request: HttpServletRequest): ResponseEntity<Void> {
        val principal = principal(request)
        sessions.revokeAll(principal.userId, com.pass.auth.application.port.RevokeReason.LOGOUT, keep = null)
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, *cookies.cleared().toTypedArray()).build()
    }

    @GetMapping("/session")
    fun session(request: HttpServletRequest): SessionResponse {
        val principal = principal(request)
        return SessionResponse(profiles.view(principal.userId), sessions.current(principal).absoluteExpiresAt)
    }

    @PostMapping("/password")
    fun changePassword(@RequestBody body: PasswordChangeRequest, request: HttpServletRequest): ResponseEntity<Void> {
        passwords.change(principal(request), body.currentPassword, body.newPassword)
        return ResponseEntity.noContent().build()
    }

    /**
     * 1회용 재확인 (02 6.2): the password again for one action on one target (`STRATEGY_ENABLE` + strategy ID, 사용자 결정
     * 2026-12-13). The answer's token goes with that one request as `X-Step-Up-Token`; it works once within 2 minutes.
     */
    @PostMapping("/step-up")
    fun stepUp(@RequestBody body: StepUpRequest, request: HttpServletRequest): ResponseEntity<com.pass.auth.application.IssuedStepUp> =
        ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(stepUps.issue(principal(request), body.password, body.purpose, body.target))

    @PostMapping("/password/reset-request")
    fun requestReset(@RequestBody body: EmailRequest): ResponseEntity<AcceptedResponse> {
        passwords.requestReset(body.email)
        return accepted()
    }

    @PostMapping("/password/reset")
    fun reset(@RequestBody body: ResetRequest): ResponseEntity<Void> {
        passwords.reset(body.token, body.newPassword)
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, *cookies.cleared().toTypedArray()).build()
    }

    private fun principal(request: HttpServletRequest): Principal = request.principal(sessions)

    private fun sessionCookies(opened: OpenedSession): List<String> = cookies.session(opened, clock.instant())

    private fun <T : Any> ok(setCookies: List<String>, body: T): ResponseEntity<T> =
        ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, *setCookies.toTypedArray()).header(HttpHeaders.CACHE_CONTROL, "no-store").body(body)

    private fun accepted() = ResponseEntity.accepted().body(AcceptedResponse("CHECK_EMAIL"))
}
