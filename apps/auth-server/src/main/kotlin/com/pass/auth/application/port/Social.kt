package com.pass.auth.application.port

import com.pass.auth.domain.SocialIdentity
import com.pass.auth.domain.SocialProvider
import java.time.Duration

interface SocialIdentities {
    fun find(provider: SocialProvider, subject: String): SocialIdentity?
    fun ofUser(userId: String): List<SocialIdentity>
    fun save(identity: SocialIdentity): SocialIdentity
    fun delete(identity: SocialIdentity)
}

/** What the provider vouched for, after the ID token was verified. Provider tokens are dropped before this. */
data class SocialProfile(val provider: SocialProvider, val subject: String, val email: String?, val emailVerified: Boolean, val name: String?)

data class AuthorizationRequest(val state: String, val nonce: String, val codeChallenge: String?, val redirectUri: String)

/** OpenID Connect with each provider (Authorization Code + PKCE where supported, 09 6.1). */
interface SocialSignIn {
    fun enabled(): List<SocialProvider>
    fun usesPkce(provider: SocialProvider): Boolean
    fun authorizationUrl(provider: SocialProvider, request: AuthorizationRequest): String

    /** Exchanges the code and verifies the ID token (signature, iss, aud, exp, nonce). Throws when anything is off. */
    fun signIn(provider: SocialProvider, code: String, codeVerifier: String?, nonce: String, redirectUri: String, appleUser: String?): SocialProfile
}

/** STEP_UP (아키텍처 T-6, 사용자 결정 2026-12-13): a social account without a password confirms a risky action by logging in again. */
enum class OAuthMode { LOGIN, LINK, STEP_UP }

/** A started login, kept until the provider sends the browser back (`auth:oauth:state:*`, 10 minutes, used once). */
data class OAuthState(val provider: SocialProvider, val mode: OAuthMode, val codeVerifier: String?, val nonce: String, val userId: String?, val next: String,
                      /** STEP_UP only: the session, the action and its target the one-time token will be for. */
                      val sessionId: String? = null, val purpose: String? = null, val target: String? = null)

/** A first social login waiting for the terms (`auth:oauth:pending:*`). */
data class PendingSignUp(val profile: SocialProfile)

interface OAuthStates {
    fun saveState(key: String, state: OAuthState, ttl: Duration)
    fun takeState(key: String): OAuthState?
    fun savePending(key: String, pending: PendingSignUp, ttl: Duration)
    fun pending(key: String): PendingSignUp?
    fun deletePending(key: String)
}
