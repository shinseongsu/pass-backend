package com.pass.auth.application

import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.AppUser
import com.pass.auth.domain.ClientNetwork
import com.pass.auth.domain.EmailAddress
import com.pass.auth.domain.EmailTokenPurpose
import com.pass.auth.domain.LocalCredential
import com.pass.auth.domain.OpaqueToken
import com.pass.auth.domain.PasswordPolicy
import com.pass.auth.domain.SignupInvitations
import com.pass.contracts.event.AuthUserPayload
import com.pass.contracts.event.UserEventType
import com.pass.core.UuidV7
import java.time.Clock
import java.time.Duration
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class SignUpCommand(val email: String, val password: String, val displayName: String, val agreements: List<AgreementInput>)

/**
 * Email + password sign-up and address confirmation (09-회원-가상계좌.md 6.1).
 * Every accepted request gets the same answer whether or not the address is already registered; the mailbox
 * owner learns the difference by mail. An unconfirmed sign-up can be replaced by a newer one for the same
 * address, because only the mailbox owner can confirm either of them.
 */
@Service
class SignUpService(
    private val accounts: UserAccounts,
    private val links: EmailLinkService,
    private val hasher: PasswordHasher,
    private val counters: Counters,
    private val events: EventLog,
    private val terms: TermsCatalog,
    private val mails: AuthMails,
    private val settings: AuthSettings,
    private val invitations: SignupInvitations,
    private val clock: Clock,
) {
    @Transactional
    fun signUp(command: SignUpCommand, client: ClientNetwork) {
        val email = EmailAddress.normalize(command.email) ?: throw AuthFailure.badRequest("INVALID_EMAIL", "이메일 주소를 확인해 주세요.")
        if (!invitations.invited(email)) {
            AuthLog.event("auth.signup.requested", "not_invited", fields = arrayOf("email" to EmailAddress.masked(email)))
            throw AuthFailure.notInvited()
        }
        val name = command.displayName.trim()
        if (name.isEmpty() || name.length > MAX_NAME) throw AuthFailure.badRequest("INVALID_NAME", "이름은 1~40자로 입력해 주세요.")
        PasswordPolicy.violation(command.password, email)?.let { throw AuthFailure.passwordPolicy(it) }
        val now = clock.instant()
        val userId = UuidV7.next().toString()
        val agreements = terms.agreements(userId, command.agreements, now)
        val attempts = counters.increment("auth:signup:rate:${OpaqueToken.hash(client.ip)}", Duration.ofHours(1))
        if (attempts > settings.signup.perIpPerHour) throw AuthFailure.rateLimited(Duration.ofHours(1).seconds)
        // Hash in every branch so the answer takes the same time whether the address exists or not.
        val hash = hasher.hash(command.password)
        val existing = accounts.credentialByEmail(email)
        when {
            existing == null -> create(userId, email, name, hash, agreements)
            existing.verified -> links.notify(existing.userId, mails.alreadyRegistered(email))
            else -> replacePending(existing.userId, email, name, hash, command.agreements)
        }
        AuthLog.event("auth.signup.requested", "accepted", fields = arrayOf("email" to EmailAddress.masked(email)))
    }

    @Transactional
    fun confirmEmail(rawToken: String) {
        val now = clock.instant()
        val token = links.consume(rawToken, EmailTokenPurpose.VERIFY_EMAIL, now)
        val credential = accounts.credential(token.userId) ?: throw AuthFailure.tokenInvalid()
        val user = accounts.user(token.userId) ?: throw AuthFailure.tokenInvalid()
        val firstTime = !credential.verified
        credential.markVerified(now)
        user.confirmEmail(credential.loginEmail, now)
        accounts.save(credential)
        accounts.save(user)
        if (firstTime) events.user(AuthUserPayload(UserEventType.ACTIVATED, user.id), ACTIVATED_VERSION, now)
        AuthLog.event("auth.email.verified", "ok", fields = arrayOf("userId" to user.id))
    }

    /** "다시 보내기". Always the same answer; only unconfirmed addresses get a new link. */
    @Transactional
    fun resendConfirmation(rawEmail: String) {
        val email = EmailAddress.normalize(rawEmail) ?: return
        val credential = accounts.credentialByEmail(email)?.takeIf { !it.verified } ?: return
        links.send(credential.userId, EmailTokenPurpose.VERIFY_EMAIL, clock.instant()) { mails.verify(email, it) }
    }

    private fun create(userId: String, email: String, name: String, hash: String, agreements: List<com.pass.auth.domain.TermsAgreement>) {
        val now = clock.instant()
        accounts.save(AppUser(userId, name))
        accounts.save(LocalCredential(userId, email, hash, now))
        accounts.saveTerms(agreements)
        links.send(userId, EmailTokenPurpose.VERIFY_EMAIL, now) { mails.verify(email, it) }
    }

    private fun replacePending(userId: String, email: String, name: String, hash: String, inputs: List<AgreementInput>) {
        val now = clock.instant()
        val user = accounts.user(userId) ?: return
        val credential = accounts.credential(userId) ?: return
        user.renamePending(name)
        credential.changePassword(hash, now)
        accounts.save(user)
        accounts.save(credential)
        accounts.saveTerms(terms.agreements(userId, inputs, now))
        links.send(userId, EmailTokenPurpose.VERIFY_EMAIL, now) { mails.verify(email, it) }
    }

    private companion object {
        const val MAX_NAME = 40
        /** `auth.user` versions follow the life of an account: activated (1), withdrawn (2). */
        const val ACTIVATED_VERSION = 1L
    }
}
