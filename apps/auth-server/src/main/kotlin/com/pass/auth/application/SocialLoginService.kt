package com.pass.auth.application

import com.pass.auth.application.port.AuthorizationRequest
import com.pass.auth.application.port.OAuthMode
import com.pass.auth.application.port.OAuthState
import com.pass.auth.application.port.OAuthStates
import com.pass.auth.application.port.PendingSignUp
import com.pass.auth.application.port.SocialIdentities
import com.pass.auth.application.port.SocialProfile
import com.pass.auth.application.port.SocialSignIn
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.OpaqueToken
import com.pass.auth.domain.SocialIdentity
import com.pass.auth.domain.SocialProvider
import com.pass.core.UuidV7
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.util.Base64
import org.slf4j.event.Level
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

sealed interface SocialOutcome {
    data class LoggedIn(val result: LoginResult, val next: String) : SocialOutcome
    /** First login with this provider account: the browser gets [pendingKey] as a cookie and agrees to the terms. */
    data class NeedsSignUp(val pendingKey: String, val provider: SocialProvider, val next: String) : SocialOutcome
    data class Linked(val provider: SocialProvider) : SocialOutcome
    /** T-6: the user logged in again with a linked social account; [stepUp] is the one-time token for [target]. */
    data class SteppedUp(val stepUp: IssuedStepUp, val target: String, val next: String) : SocialOutcome
    /** [reason] is a short code the screen turns into a message (never provider error text). */
    data class Failed(val reason: String, val mode: OAuthMode) : SocialOutcome
}

/**
 * Social login (09-회원-가상계좌.md 6.1). Users are found only by (provider, subject) — never by email.
 * Provider calls run outside database transactions; only our own writes are transactional.
 */
@Service
class SocialLoginService(
    private val signIn: SocialSignIn,
    private val states: OAuthStates,
    private val identities: SocialIdentities,
    private val signUp: SocialSignUpService,
    private val login: SocialSessionOpener,
    private val settings: AuthSettings,
    private val stepUps: StepUpService,
    private val transactions: TransactionTemplate,
    private val clock: Clock,
) {
    fun providers(): List<SocialProvider> = signIn.enabled()

    /** The provider's login page for this browser. LINK needs the logged-in [userId]. */
    fun start(provider: SocialProvider, mode: OAuthMode, userId: String?, next: String?): String {
        if (provider !in signIn.enabled()) throw AuthFailure(404, "PROVIDER_DISABLED", "지금은 이 방법으로 로그인할 수 없습니다.")
        val state = OpaqueToken.generate()
        val nonce = OpaqueToken.generate()
        val verifier = if (signIn.usesPkce(provider)) OpaqueToken.generate(48) else null
        states.saveState(OpaqueToken.hash(state), OAuthState(provider, mode, verifier, nonce, userId, safeNext(next)), STATE_TTL)
        AuthLog.event("auth.oauth.started", "ok", fields = arrayOf("provider" to provider.key, "mode" to mode.name))
        return signIn.authorizationUrl(provider, AuthorizationRequest(state, nonce, verifier?.let(::challenge), redirectUri(provider)))
    }

    /**
     * T-6 (사용자 결정 2026-12-13): a social account without a password confirms a risky action by logging in again with
     * a provider linked to it. The token is for [principal]'s session, [purpose] and [target], like the password one.
     */
    fun startStepUp(provider: SocialProvider, principal: Principal, purpose: String?, target: String?, next: String?): String {
        stepUps.check(purpose, target)
        if (identities.ofUser(principal.userId).none { it.provider == provider }) {
            throw AuthFailure.badRequest("PROVIDER_NOT_LINKED", "이 계정에 연결된 로그인 방법이 아닙니다.")
        }
        if (provider !in signIn.enabled()) throw AuthFailure(404, "PROVIDER_DISABLED", "지금은 이 방법으로 로그인할 수 없습니다.")
        val state = OpaqueToken.generate()
        val nonce = OpaqueToken.generate()
        val verifier = if (signIn.usesPkce(provider)) OpaqueToken.generate(48) else null
        states.saveState(OpaqueToken.hash(state), OAuthState(provider, OAuthMode.STEP_UP, verifier, nonce, principal.userId, safeNext(next),
            principal.sessionId, purpose, target), STATE_TTL)
        AuthLog.event("auth.oauth.started", "ok", fields = arrayOf("provider" to provider.key, "mode" to OAuthMode.STEP_UP.name))
        return signIn.authorizationUrl(provider, AuthorizationRequest(state, nonce, verifier?.let(::challenge), redirectUri(provider)))
    }

    private fun steppedUp(profile: SocialProfile, started: OAuthState): SocialOutcome {
        val identity = identities.find(profile.provider, profile.subject)
        if (identity == null || identity.userId != started.userId) return failed(profile.provider, OAuthMode.STEP_UP, "other-account")
        val issued = stepUps.grant(identity.userId, started.sessionId!!, started.purpose!!, started.target!!, profile.provider.key)
        return SocialOutcome.SteppedUp(issued, started.target, started.next)
    }

    fun callback(provider: SocialProvider, code: String?, state: String?, error: String?, appleUser: String?,
                 deviceKey: String?, client: ClientNetwork): SocialOutcome {
        val started = state?.takeIf { it.length <= MAX_PARAM }?.let { states.takeState(OpaqueToken.hash(it)) }
            ?.takeIf { it.provider == provider } ?: return failed(provider, OAuthMode.LOGIN, "state")
        if (error != null || code.isNullOrBlank() || code.length > MAX_PARAM) return failed(provider, started.mode, if (error != null) "cancelled" else "code")
        val profile = try {
            signIn.signIn(provider, code, started.codeVerifier, started.nonce, redirectUri(provider), appleUser)
        } catch (failure: RuntimeException) {
            AuthLog.event("auth.oauth.failed", "rejected", Level.WARN, "provider" to provider.key, "errorClass" to failure.javaClass.simpleName)
            return SocialOutcome.Failed("provider", started.mode)
        }
        return when (started.mode) {
            OAuthMode.LINK -> link(profile, started.userId ?: return failed(provider, started.mode, "state"))
            OAuthMode.STEP_UP -> steppedUp(profile, started)
            OAuthMode.LOGIN -> transactions.execute { loginOrPending(profile, started, deviceKey, client) }!!
        }
    }

    private fun loginOrPending(profile: SocialProfile, started: OAuthState, deviceKey: String?, client: ClientNetwork): SocialOutcome {
        val identity = identities.find(profile.provider, profile.subject)
        if (identity != null) {
            val result = login.open(identity, deviceKey, client) ?: return failed(profile.provider, started.mode, "unavailable")
            AuthLog.event("auth.oauth.completed", "ok", fields = arrayOf("provider" to profile.provider.key, "userId" to identity.userId))
            return SocialOutcome.LoggedIn(result, started.next)
        }
        val key = OpaqueToken.generate()
        states.savePending(OpaqueToken.hash(key), PendingSignUp(profile), PENDING_TTL)
        AuthLog.event("auth.oauth.completed", "pending_signup", fields = arrayOf("provider" to profile.provider.key))
        return SocialOutcome.NeedsSignUp(key, profile.provider, started.next)
    }

    private fun link(profile: SocialProfile, userId: String): SocialOutcome = transactions.execute {
        val existing = identities.find(profile.provider, profile.subject)
        when {
            existing?.userId == userId -> SocialOutcome.Linked(profile.provider)
            existing != null -> failed(profile.provider, OAuthMode.LINK, "already-linked")
            identities.ofUser(userId).any { it.provider == profile.provider } -> failed(profile.provider, OAuthMode.LINK, "provider-taken")
            else -> {
                identities.save(SocialIdentity(UuidV7.next().toString(), userId, profile.provider, profile.subject, clock.instant()))
                AuthLog.event("auth.identity.linked", "ok", fields = arrayOf("provider" to profile.provider.key, "userId" to userId))
                SocialOutcome.Linked(profile.provider)
            }
        }
    }!!

    fun pending(rawKey: String?): SocialProfile? = rawKey?.takeIf { it.length <= MAX_PARAM }?.let { states.pending(OpaqueToken.hash(it))?.profile }

    fun completeSignUp(rawKey: String?, displayName: String, agreements: List<AgreementInput>, deviceKey: String?, client: ClientNetwork): LoginResult {
        val key = rawKey?.takeIf { it.length <= MAX_PARAM }?.let(OpaqueToken::hash) ?: throw expired()
        val profile = states.pending(key)?.profile ?: throw expired()
        val result = signUp.create(profile, displayName, agreements, deviceKey, client)
        states.deletePending(key)
        return result
    }

    fun redirectUri(provider: SocialProvider) = "${settings.webBaseUrl}/api/v1/auth/oauth/${provider.key}/callback"

    private fun failed(provider: SocialProvider, mode: OAuthMode, reason: String): SocialOutcome.Failed {
        AuthLog.event("auth.oauth.failed", "rejected", Level.WARN, "provider" to provider.key, "reason" to reason)
        return SocialOutcome.Failed(reason, mode)
    }

    private fun expired() = AuthFailure(401, "SIGNUP_EXPIRED", "가입 시간이 지났습니다. 처음부터 다시 시도해 주세요.")

    companion object {
        val STATE_TTL: Duration = Duration.ofMinutes(10)
        val PENDING_TTL: Duration = Duration.ofMinutes(10)
        private const val MAX_PARAM = 2048

        /** PKCE S256 (RFC 7636). */
        fun challenge(verifier: String): String = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)))

        /**
         * Only paths on this site are followed after login. Browsers drop tabs and line breaks and read `\` as `/`,
         * so `/\t/evil` would become `//evil`: no spaces, control characters or backslashes at all (보안 점검 2026-12-09).
         */
        fun safeNext(next: String?): String =
            next?.takeIf { it.length <= 512 && SAFE_NEXT.matches(it) } ?: "/"

        private val SAFE_NEXT = Regex("^/(?!/)[^\\\\\\s\\x00-\\x1f\\x7f]*$")
    }
}
