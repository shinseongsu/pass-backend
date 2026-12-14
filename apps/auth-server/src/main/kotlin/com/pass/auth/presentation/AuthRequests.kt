package com.pass.auth.presentation

import com.pass.auth.application.AgreementInput
import com.pass.auth.application.AuthFailure
import com.pass.auth.application.Principal
import com.pass.auth.application.SessionService
import com.pass.auth.application.UserView
import com.pass.auth.domain.ClientNetwork
import com.pass.support.internalapi.InternalAuthFilter
import jakarta.servlet.http.HttpServletRequest
import java.time.Instant

data class SignUpRequest(val email: String = "", val password: String = "", val displayName: String = "", val agreements: List<AgreementInput> = emptyList())

data class EmailRequest(val email: String = "")

data class TokenRequest(val token: String = "")

data class LoginRequest(val email: String = "", val password: String = "")

data class ResetRequest(val token: String = "", val newPassword: String = "")

data class PasswordChangeRequest(val currentPassword: String = "", val newPassword: String = "")

/** 1회용 재확인 (02 6.2): `purpose` STRATEGY_ENABLE, `target` the strategy ID. */
data class StepUpRequest(val password: String = "", val purpose: String = "", val target: String = "")

data class AcceptedResponse(val status: String)

data class LoginResponse(val user: UserView, val sessionExpiresAt: Instant, val accessExpiresAt: Instant, val newDevice: Boolean)

data class RefreshResponse(val accessExpiresAt: Instant, val sessionExpiresAt: Instant)

data class SessionResponse(val user: UserView, val sessionExpiresAt: Instant)

data class TermsResponse(val code: String, val version: String, val title: String, val required: Boolean)

/** The caller's network as forwarded by the gateway (signed request), never from the browser directly. */
internal fun HttpServletRequest.client(): ClientNetwork =
    ClientNetwork(getHeader(CLIENT_IP_HEADER)?.takeIf { it.isNotBlank() } ?: remoteAddr, getHeader("User-Agent"))

/** The user ID the gateway signed into the request, if any. */
internal fun HttpServletRequest.signedUserId(): String? = getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?

/** The access-token owner; must agree with the user the gateway signed into the request. */
internal fun HttpServletRequest.principal(sessions: SessionService): Principal {
    val principal = sessions.authenticate(cookie(AuthCookies.ACCESS))
    val signed = signedUserId()
    if (signed != null && signed != principal.userId) throw AuthFailure.unauthenticated()
    return principal
}

internal fun HttpServletRequest.cookie(name: String): String? = cookies?.firstOrNull { it.name == name }?.value

internal const val CLIENT_IP_HEADER = "X-Pass-Client-Ip"

data class SocialCompleteRequest(val displayName: String = "", val agreements: List<AgreementInput> = emptyList())

data class PendingSignUpResponse(val provider: String, val name: String?, val email: String?)

data class WithdrawRequest(val password: String? = null)

data class IdentityResponse(val provider: String, val linkedAt: String, val lastLoginAt: String?)

data class LoginMethodsResponse(val email: String?, val hasPassword: Boolean, val identities: List<IdentityResponse>, val available: List<String>)
