package com.pass.auth.application

import com.pass.auth.application.port.AccessTokenIssuer
import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.Devices
import com.pass.auth.application.port.EmailTokens
import com.pass.auth.application.port.EventLog
import com.pass.auth.application.port.IssuedToken
import com.pass.auth.application.port.Mailer
import com.pass.auth.application.port.OutgoingMail
import com.pass.auth.application.port.PasswordHasher
import com.pass.auth.application.port.RevokeReason
import com.pass.auth.application.port.Rotation
import com.pass.auth.application.port.SessionRecord
import com.pass.auth.application.port.SessionStore
import com.pass.auth.application.port.UserAccounts
import com.pass.auth.domain.AppUser
import com.pass.auth.domain.EmailToken
import com.pass.auth.domain.EmailTokenPurpose
import com.pass.auth.domain.LocalCredential
import com.pass.auth.domain.TermsAgreement
import com.pass.auth.domain.TermsDocument
import com.pass.auth.domain.UserDevice
import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.AuthUserPayload
import com.pass.contracts.internal.auth.JwkSet
import com.pass.support.authtoken.TokenCheck
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** In-memory stand-ins for every port, so the rules can be tested without MySQL, Redis or SMTP. */
class Fixture(start: Instant = Instant.parse("2026-12-08T00:00:00Z")) {
    var now: Instant = start
    val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }
    val users = mutableMapOf<String, AppUser>()
    val credentials = mutableMapOf<String, LocalCredential>()
    val terms = mutableListOf<TermsAgreement>()
    val tokens = mutableListOf<EmailToken>()
    val devices = mutableListOf<UserDevice>()
    val counters = mutableMapOf<String, Long>()
    val mails = mutableListOf<OutgoingMail>()
    val security = mutableListOf<AuthSecurityPayload>()
    val userEvents = mutableListOf<AuthUserPayload>()
    val sessions = mutableMapOf<String, SessionRecord>()
    val revoked = mutableMapOf<String, RevokeReason>()
    var burned = 0

    val settings = AuthSettings(
        terms = listOf(TermsDocument("SERVICE", "v1", "이용약관", true), TermsDocument("PRIVACY", "v1", "개인정보", true),
            TermsDocument("MARKETING", "v1", "알림", false)),
        mail = AuthSettings.Mail(from = "pass <no-reply@pass.local>"),
        webBaseUrl = "http://localhost:3000",
        signup = AuthSettings.Signup(allowedEmails = listOf("@example.com")),
    )
    val invitations = com.pass.auth.domain.SignupInvitations(settings.signup.allowedEmails)

    val accounts = object : UserAccounts {
        override fun user(id: String) = users[id]
        override fun credentialByEmail(email: String) = credentials.values.firstOrNull { it.loginEmail == email }
        override fun credential(userId: String) = credentials[userId]
        override fun save(user: AppUser) = user.also { users[it.id] = it }
        override fun save(credential: LocalCredential) = credential.also { credentials[it.userId] = it }
        override fun saveTerms(agreements: List<TermsAgreement>) {
            terms += agreements.filter { new -> terms.none { it.id == new.id } }
        }
        override fun deleteCredential(userId: String) { credentials.remove(userId) }
    }
    val emailTokens = object : EmailTokens {
        override fun save(token: EmailToken) = token.also { if (it !in tokens) tokens += it }
        override fun byHash(hash: String) = tokens.firstOrNull { it.tokenHash == hash }
        override fun retireOpen(userId: String, purpose: EmailTokenPurpose, now: Instant): Long {
            val open = tokens.filter { it.userId == userId && it.purpose == purpose && it.usable(now) }
            open.forEach { it.use(now) }
            return open.size.toLong()
        }
    }
    val deviceStore = object : Devices {
        override fun find(userId: String, deviceKeyHash: String) = devices.firstOrNull { it.userId == userId && it.deviceKeyHash == deviceKeyHash }
        override fun save(device: UserDevice) = device.also { if (it !in devices) devices += it }
        override fun deleteAll(userId: String) { devices.removeIf { it.userId == userId } }
    }
    val counterStore = object : Counters {
        override fun increment(key: String, ttl: Duration) = (counters.getOrDefault(key, 0) + 1).also { counters[key] = it }
        override fun get(key: String) = counters.getOrDefault(key, 0)
        override fun delete(key: String) { counters.remove(key) }
    }
    /** "hash:<password>" is enough to test the rules; the real hasher has its own test. */
    val hasher = object : PasswordHasher {
        override fun hash(raw: String) = "hash:$raw"
        override fun matches(raw: String, hash: String) = hash == "hash:$raw"
        override fun burn(raw: String) { burned++ }
    }
    val mailer = object : Mailer { override fun send(mail: OutgoingMail) { mails += mail } }
    val events = object : EventLog {
        override fun security(payload: AuthSecurityPayload, occurredAt: Instant) { security += payload }
        override fun user(payload: AuthUserPayload, version: Long, occurredAt: Instant) { userEvents += payload }
    }
    val issuer = object : AccessTokenIssuer {
        override fun issue(userId: String, sessionId: String, roles: List<String>, now: Instant, audience: String) =
            IssuedToken("at:$audience:$userId:$sessionId", now.plusSeconds(600))
        override fun check(token: String, now: Instant, audience: String): TokenCheck {
            val parts = token.split(':')
            if (parts.size != 4 || parts[0] != "at" || parts[1] != audience) return TokenCheck.Invalid("fake")
            return TokenCheck.Valid(com.pass.support.authtoken.AccessClaims("pass-auth", audience, parts[2], parts[3], emptyList(), 0, Long.MAX_VALUE, "j"))
        }
        override fun jwks() = JwkSet(emptyList())
    }
    val sessionStore = object : SessionStore {
        override fun create(session: SessionRecord, refreshHash: String, ttl: Duration) { sessions[session.sessionId] = session }
        override fun find(sessionId: String) = sessions[sessionId]
        override fun rotate(oldHash: String, newHash: String, now: Instant, refreshTtl: Duration, grace: Duration): Rotation = Rotation.Unknown
        override fun sessionIdForRefresh(refreshHash: String): String? = null
        override fun revoke(sessionId: String, reason: RevokeReason) { sessions.remove(sessionId); revoked[sessionId] = reason }
        override fun sessionsOf(userId: String) = sessions.values.filter { it.userId == userId }.map { it.sessionId }.toSet()
    }

    val links = EmailLinkService(emailTokens, counterStore, mailer, settings)
    val authMails = AuthMails(settings)
    val sessionService = SessionService(sessionStore, issuer, events, settings, clock)
    val signUp = SignUpService(accounts, links, hasher, counterStore, events, TermsCatalog(settings), authMails, settings, invitations, clock)
    val login = LoginService(accounts, hasher, counterStore, events, sessionService, DeviceService(deviceStore, events), clock)
    val passwords = PasswordService(accounts, links, hasher, sessionService, counterStore, events, authMails, clock)

    val requiredTerms = listOf(AgreementInput("SERVICE", "v1", true), AgreementInput("PRIVACY", "v1", true))

    /** The raw token in the last mail's link. */
    fun lastLinkToken(): String = Regex("token=([A-Za-z0-9_-]+)").find(mails.last().body)!!.groupValues[1]
}
