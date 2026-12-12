package com.pass.gateway.application

import com.pass.gateway.domain.AccessPolicy
import com.pass.gateway.domain.Requirement
import com.pass.support.authtoken.AccessTokens
import com.pass.support.authtoken.TokenAudience
import com.pass.support.authtoken.TokenCheck
import java.security.PublicKey
import java.time.Clock
import org.springframework.stereotype.Service
import reactor.core.publisher.Mono

/** The checked caller of a request. Its user ID is signed into the forwarded request as `X-Pass-User-Id`. */
data class Principal(val userId: String, val sessionId: String, val requirement: Requirement, val expiresAt: Long = Long.MAX_VALUE)

sealed interface Access {
    data class Granted(val principal: Principal?) : Access
    data class Denied(val status: Int, val code: String, val message: String) : Access
}

/** auth-server's public keys (`/internal/v1/auth/jwks`), cached. */
interface PublicKeySource {
    /** The cached keys, fetched when missing or older than the cache time; stale keys are used if auth is down. */
    fun keys(): Mono<Map<String, PublicKey>>

    /** Fetches again for an unknown key ID (key rotation), at most once per short interval. */
    fun refreshed(): Mono<Map<String, PublicKey>>
}

enum class SessionState { ACTIVE, REVOKED, MISSING }

/** Redis `auth:session:{sid}` / `auth:revoked:{sid}` (02 5.2). Errors mean "could not check". */
interface SessionPresence {
    fun state(requirement: Requirement, sessionId: String): Mono<SessionState>
}

/**
 * Login check at the entrance (02-입구-인증-관리.md 6.1.3, 09 16장):
 * customer tokens (`pass_at`, aud pass-user) only on /api, operator tokens (`pass_admin_at`, aud pass-admin) only on
 * /admin/v1. When Redis cannot be read, reads pass on the signature alone and everything else is refused (503).
 */
@Service
class AccessCheck(private val keys: PublicKeySource, private val sessions: SessionPresence, private val clock: Clock = Clock.systemUTC()) {
    fun check(method: String, path: String, cookie: (String) -> String?): Mono<Access> {
        val requirement = AccessPolicy.requirement(method, path)
        if (requirement == Requirement.NONE) return Mono.just(Access.Granted(null))
        val customer = requirement == Requirement.CUSTOMER
        val token = cookie(if (customer) CUSTOMER_COOKIE else OPERATOR_COOKIE)
            ?: return Mono.just(denied("UNAUTHENTICATED", "로그인이 필요합니다."))
        val audience = if (customer) TokenAudience.USER else TokenAudience.ADMIN
        return keys.keys()
            .flatMap { known ->
                val first = verify(token, audience, known)
                if (first is TokenCheck.UnknownKey) keys.refreshed().map { verify(token, audience, it) } else Mono.just(first)
            }
            .flatMap { check -> decide(check, requirement, method) }
            .onErrorResume { Mono.just(Access.Denied(503, "AUTH_UNAVAILABLE", "로그인 확인을 잠시 할 수 없습니다.")) }
    }

    private fun verify(token: String, audience: String, keys: Map<String, PublicKey>): TokenCheck =
        AccessTokens.check(token, audience, keys::get, clock.instant().epochSecond)

    private fun decide(check: TokenCheck, requirement: Requirement, method: String): Mono<Access> = when (check) {
        is TokenCheck.Expired -> Mono.just(denied("TOKEN_EXPIRED", "로그인이 만료되었습니다."))
        is TokenCheck.UnknownKey, is TokenCheck.Invalid -> Mono.just(denied("UNAUTHENTICATED", "로그인이 필요합니다."))
        is TokenCheck.Valid -> {
            val principal = Principal(check.claims.subject, check.claims.sessionId, requirement, check.claims.expiresAt)
            sessions.state(requirement, principal.sessionId)
                .map { state ->
                    when (state) {
                        SessionState.ACTIVE -> Access.Granted(principal)
                        SessionState.REVOKED -> denied("SESSION_REVOKED", "로그아웃되었습니다. 다시 로그인해 주세요.")
                        SessionState.MISSING -> denied("SESSION_EXPIRED", "로그인이 만료되었습니다. 다시 로그인해 주세요.")
                    }
                }
                // "확인할 수 없으면 보내지 않는다": only reads continue on the signature (token lives 10 minutes at most).
                .onErrorResume {
                    Mono.just(if (method == "GET" && requirement == Requirement.CUSTOMER) Access.Granted(principal)
                    else Access.Denied(503, "AUTH_UNAVAILABLE", "로그인 확인을 잠시 할 수 없습니다."))
                }
        }
    }

    /**
     * Re-check of an open stream (02 6.1.4, every 60s): the token must not have expired and the session must still exist.
     * When Redis cannot be read the stream stays open like a read (the token itself ends it within 10 minutes).
     */
    fun stillValid(principal: Principal): Mono<Boolean> {
        if (clock.instant().epochSecond >= principal.expiresAt) return Mono.just(false)
        return sessions.state(principal.requirement, principal.sessionId).map { it == SessionState.ACTIVE }.onErrorReturn(true)
    }

    private fun denied(code: String, message: String) = Access.Denied(401, code, message)

    companion object {
        const val CUSTOMER_COOKIE = "pass_at"
        const val OPERATOR_COOKIE = "pass_admin_at"
    }
}
