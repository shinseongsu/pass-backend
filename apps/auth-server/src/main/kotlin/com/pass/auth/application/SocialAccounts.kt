package com.pass.auth.application

import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.SocialIdentities
import com.pass.auth.application.port.SocialProfile
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.AppUser
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.EmailAddress
import com.pass.auth.domain.SocialIdentity
import com.pass.auth.domain.UserStatus
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.AuthUserPayload
import com.pass.contracts.event.SecurityEventType
import com.pass.contracts.event.UserEventType
import com.pass.core.UuidV7
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** Opens a session for a user found by their social identity. */
@Service
class SocialSessionOpener(
    private val accounts: UserAccounts,
    private val identities: SocialIdentities,
    private val devices: DeviceService,
    private val sessions: SessionService,
    private val events: EventLog,
    private val clock: Clock,
) {
    /** Null when the account cannot log in (withdrawn or not active). */
    @Transactional
    fun open(identity: SocialIdentity, deviceKey: String?, client: ClientNetwork): LoginResult? {
        val now = clock.instant()
        val user = accounts.user(identity.userId)?.takeIf { it.status == UserStatus.ACTIVE } ?: return null
        identity.loggedIn(now)
        identities.save(identity)
        val device = devices.recognise(user.id, deviceKey, client, now)
        val opened = sessions.open(user, device.deviceId, now)
        events.security(AuthSecurityPayload(SecurityEventType.LOGIN_SUCCEEDED, user.id, SecurityEventType.LOGIN_SUCCEEDED.severity,
            client.ipMasked, deviceId = device.deviceId, newDevice = device.isNew, reason = identity.provider.name), now)
        return LoginResult(user, opened, device)
    }
}

/** First social login: the user agreed to the terms, so the account is created active (09 6.1 rule 5). */
@Service
class SocialSignUpService(
    private val accounts: UserAccounts,
    private val identities: SocialIdentities,
    private val terms: TermsCatalog,
    private val opener: SocialSessionOpener,
    private val events: EventLog,
    private val invitations: com.pass.auth.domain.SignupInvitations,
    private val clock: Clock,
) {
    @Transactional
    fun create(profile: SocialProfile, displayName: String, agreements: List<AgreementInput>, deviceKey: String?, client: ClientNetwork): LoginResult {
        val now = clock.instant()
        val name = displayName.trim()
        if (name.isEmpty() || name.length > MAX_NAME) throw AuthFailure.badRequest("INVALID_NAME", "이름은 1~40자로 입력해 주세요.")
        // Two tabs finishing the same sign-up: the second one simply logs in.
        identities.find(profile.provider, profile.subject)?.let { existing ->
            return opener.open(existing, deviceKey, client) ?: throw AuthFailure.unauthenticated()
        }
        // Only an address the provider says it checked becomes the contact address, and only an invited one may join (B1).
        val checked = profile.email?.takeIf { profile.emailVerified }?.let(EmailAddress::normalize)
        if (!invitations.invited(checked)) {
            AuthLog.event("auth.signup.requested", "not_invited", fields = arrayOf("method" to profile.provider.key))
            throw AuthFailure.notInvited()
        }
        val user = AppUser(UuidV7.next().toString(), name)
        val rows = terms.agreements(user.id, agreements, now)
        user.activateSocial(checked, now)
        accounts.save(user)
        accounts.saveTerms(rows)
        val identity = identities.save(SocialIdentity(UuidV7.next().toString(), user.id, profile.provider, profile.subject, now))
        events.user(AuthUserPayload(UserEventType.ACTIVATED, user.id), ACTIVATED_VERSION, now)
        AuthLog.event("auth.signup.requested", "activated", fields = arrayOf("method" to profile.provider.key, "userId" to user.id))
        return opener.open(identity, deviceKey, client) ?: error("a new user must be able to log in")
    }

    private companion object {
        const val MAX_NAME = 40
        const val ACTIVATED_VERSION = 1L
    }
}
