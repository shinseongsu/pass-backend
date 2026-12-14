package com.pass.auth.presentation

import com.pass.auth.application.AuthFailure
import com.pass.auth.application.ProfileService
import com.pass.auth.application.SessionService
import com.pass.auth.application.SocialLoginService
import com.pass.auth.application.SocialOutcome
import com.pass.auth.application.port.OAuthMode
import com.pass.auth.domain.SocialProvider
import jakarta.servlet.http.HttpServletRequest
import java.net.URLEncoder
import java.time.Clock
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestMethod
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Social login through the browser (09-회원-가상계좌.md 6.1). Every answer to a browser navigation is a redirect
 * to a dashboard page; failures carry only a short reason code.
 */
@RestController
@RequestMapping("/api/v1/auth/oauth")
class OAuthController(
    private val social: SocialLoginService,
    private val sessions: SessionService,
    private val profiles: ProfileService,
    private val cookies: AuthCookies,
    private val clock: Clock,
) {
    @GetMapping("/providers")
    fun providers(): List<Map<String, String>> = social.providers().map { mapOf("provider" to it.key) }

    @GetMapping("/{provider}/authorize")
    fun authorize(@PathVariable provider: String, @RequestParam(required = false) next: String?) =
        redirect(social.start(provider(provider), OAuthMode.LOGIN, null, next))

    /** Linking needs a logged-in user (the gateway checked; the session is checked again here). */
    @GetMapping("/{provider}/link")
    fun link(@PathVariable provider: String, request: HttpServletRequest) =
        redirect(social.start(provider(provider), OAuthMode.LINK, request.principal(sessions).userId, "/settings"))

    /** T-6: log in again with a linked social account to confirm one action (STRATEGY_ENABLE on one strategy). */
    @GetMapping("/{provider}/step-up")
    fun stepUp(@PathVariable provider: String, @RequestParam(required = false) purpose: String?, @RequestParam(required = false) target: String?,
               @RequestParam(required = false) next: String?, request: HttpServletRequest) =
        redirect(social.startStepUp(provider(provider), request.principal(sessions), purpose, target, next ?: "/strategies"))

    // Apple returns with a form POST (response_mode=form_post); the others with a GET.
    @RequestMapping("/{provider}/callback", method = [RequestMethod.GET, RequestMethod.POST])
    fun callback(
        @PathVariable provider: String,
        @RequestParam(required = false) code: String?,
        @RequestParam(required = false) state: String?,
        @RequestParam(required = false) error: String?,
        @RequestParam(required = false) user: String?,
        request: HttpServletRequest,
    ): ResponseEntity<Void> {
        val outcome = social.callback(provider(provider), code, state, error, user, request.cookie(AuthCookies.DEVICE), request.client())
        return when (outcome) {
            is SocialOutcome.LoggedIn -> redirect(outcome.next,
                cookies.session(outcome.result.opened, clock.instant()) + cookies.device(outcome.result.device.deviceKey))
            is SocialOutcome.NeedsSignUp -> redirect("/signup/social?provider=${outcome.provider.key}&next=${encode(outcome.next)}",
                listOf(cookies.signUp(outcome.pendingKey)))
            is SocialOutcome.Linked -> redirect("/settings?linked=${outcome.provider.key}")
            // The one-time token rides in the fragment: never sent to a server or in a Referer, used once within 2 minutes.
            is SocialOutcome.SteppedUp -> redirect("${outcome.next}#stepUp=${encode(outcome.stepUp.stepUpToken)}&target=${outcome.target}")
            is SocialOutcome.Failed -> redirect(when (outcome.mode) {
                OAuthMode.LINK -> "/settings?error=${outcome.reason}"
                OAuthMode.STEP_UP -> "/strategies?stepUpError=${outcome.reason}"
                OAuthMode.LOGIN -> "/login?notice=social-${outcome.reason}"
            })
        }
    }

    @GetMapping("/pending")
    fun pending(request: HttpServletRequest): PendingSignUpResponse {
        val profile = social.pending(request.cookie(AuthCookies.SIGNUP))
            ?: throw AuthFailure(401, "SIGNUP_EXPIRED", "가입 시간이 지났습니다. 처음부터 다시 시도해 주세요.")
        return PendingSignUpResponse(profile.provider.key, profile.name, profile.email?.takeIf { profile.emailVerified })
    }

    @PostMapping("/complete")
    fun complete(@RequestBody body: SocialCompleteRequest, request: HttpServletRequest): ResponseEntity<LoginResponse> {
        val result = social.completeSignUp(request.cookie(AuthCookies.SIGNUP), body.displayName, body.agreements,
            request.cookie(AuthCookies.DEVICE), request.client())
        val headers = cookies.session(result.opened, clock.instant()) + cookies.device(result.device.deviceKey) + cookies.signUpCleared()
        val response = LoginResponse(profiles.view(result.user.id), result.opened.session.absoluteExpiresAt,
            result.opened.access.expiresAt, result.device.isNew)
        return ResponseEntity.ok().header(HttpHeaders.SET_COOKIE, *headers.toTypedArray()).header(HttpHeaders.CACHE_CONTROL, "no-store").body(response)
    }

    private fun provider(key: String) = SocialProvider.of(key) ?: throw AuthFailure(404, "PROVIDER_UNKNOWN", "지원하지 않는 로그인 방법입니다.")

    private fun redirect(location: String, setCookies: List<String> = emptyList()): ResponseEntity<Void> =
        ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, location)
            .header(HttpHeaders.SET_COOKIE, *setCookies.toTypedArray()).header(HttpHeaders.CACHE_CONTROL, "no-store").build()

    private fun encode(value: String) = URLEncoder.encode(value, Charsets.UTF_8)
}
