package com.pass.auth.application

import com.pass.auth.application.port.Devices
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.RevokeReason
import com.pass.auth.application.port.SocialIdentities
import com.pass.auth.application.port.SocialSignIn
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.SocialProvider
import com.pass.contracts.event.AuthUserPayload
import com.pass.contracts.event.UserEventType
import java.time.Clock
import java.time.Duration
import java.time.Instant
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class LinkedIdentity(val provider: SocialProvider, val linkedAt: Instant, val lastLoginAt: Instant?)

/** The login methods of one user, and which providers this server can link right now. */
data class LoginMethods(val email: String?, val hasPassword: Boolean, val identities: List<LinkedIdentity>, val available: List<SocialProvider>)

/** Linking, unlinking and withdrawal (09-회원-가상계좌.md 6.1, 9장). */
@Service
class MembershipService(
    private val accounts: UserAccounts,
    private val identities: SocialIdentities,
    private val devices: Devices,
    private val signIn: SocialSignIn,
    private val hasher: PasswordHasher,
    private val sessions: SessionService,
    private val events: EventLog,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun methods(userId: String): LoginMethods {
        val credential = accounts.credential(userId)
        val linked = identities.ofUser(userId).map { LinkedIdentity(it.provider, it.linkedAt, it.lastLoginAt) }
        return LoginMethods(credential?.loginEmail ?: accounts.user(userId)?.contactEmail, credential != null, linked, signIn.enabled())
    }

    /** Refused when it is the last way to log in, so nobody locks themselves out. */
    @Transactional
    fun unlink(userId: String, provider: SocialProvider) {
        val all = identities.ofUser(userId)
        val target = all.firstOrNull { it.provider == provider } ?: throw AuthFailure(404, "NOT_LINKED", "연결되지 않은 로그인 방법입니다.")
        val remaining = all.size - 1 + if (accounts.credential(userId) != null) 1 else 0
        if (remaining < 1) throw AuthFailure(409, "LAST_LOGIN_METHOD", "로그인 방법이 하나만 남아 해제할 수 없습니다.")
        identities.delete(target)
        AuthLog.event("auth.identity.unlinked", "ok", fields = arrayOf("provider" to provider.key, "userId" to userId))
    }

    /**
     * Withdrawal. A password user confirms with the password; a social-only user must have logged in within the last
     * 10 minutes (the provider just checked them). Personal data goes at once; the ID stays for ledgers (09 9장).
     */
    @Transactional
    fun withdraw(principal: Principal, password: String?) {
        val now = clock.instant()
        val user = accounts.user(principal.userId) ?: throw AuthFailure.unauthenticated()
        val credential = accounts.credential(user.id)
        if (credential != null) {
            if (password.isNullOrEmpty() || !hasher.matches(password, credential.passwordHash)) throw AuthFailure.invalidCredentials()
        } else if (sessions.current(principal).createdAt.plus(RECENT_LOGIN).isBefore(now)) {
            throw AuthFailure(401, "REAUTH_REQUIRED", "보안을 위해 다시 로그인한 뒤 탈퇴해 주세요.")
        }
        user.withdraw(now)
        accounts.save(user)
        accounts.deleteCredential(user.id)
        identities.ofUser(user.id).forEach(identities::delete)
        devices.deleteAll(user.id)
        sessions.revokeAll(user.id, RevokeReason.WITHDRAWN, keep = null)
        events.user(AuthUserPayload(UserEventType.WITHDRAWN, user.id), WITHDRAWN_VERSION, now)
        AuthLog.event("auth.user.withdrawn", "ok", fields = arrayOf("userId" to user.id))
    }

    private companion object {
        val RECENT_LOGIN: Duration = Duration.ofMinutes(10)
        const val WITHDRAWN_VERSION = 2L
    }
}
