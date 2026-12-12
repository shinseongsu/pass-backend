package com.pass.auth.application.port

import com.pass.contracts.event.AuthSecurityPayload
import com.pass.contracts.event.AuthUserPayload
import com.pass.contracts.internal.auth.JwkSet
import com.pass.support.authtoken.TokenAudience
import com.pass.support.authtoken.TokenCheck
import java.time.Duration
import java.time.Instant

interface PasswordHasher {
    fun hash(raw: String): String
    fun matches(raw: String, hash: String): Boolean
    /** Same work as [matches] against a fixed hash, so a missing account takes as long as a wrong password. */
    fun burn(raw: String)
}

data class IssuedToken(val value: String, val expiresAt: Instant)

/** Access tokens. Customers get `aud=pass-user`, operators `aud=pass-admin`; one never passes for the other. */
interface AccessTokenIssuer {
    fun issue(userId: String, sessionId: String, roles: List<String>, now: Instant, audience: String = TokenAudience.USER): IssuedToken
    fun check(token: String, now: Instant, audience: String = TokenAudience.USER): TokenCheck
    fun jwks(): JwkSet
}

/** AES-GCM for secrets kept in the database (the operators' OTP secrets, `PASS_AUTH_TOTP_KEY`). */
interface SecretBox {
    fun seal(plain: ByteArray): ByteArray
    fun open(sealed: ByteArray): ByteArray
}

/** Short-lived counters in Redis (`auth:login-fail:*`, `auth:signup:rate:*`, `auth:mail:rate:*`). */
interface Counters {
    fun increment(key: String, ttl: Duration): Long
    fun get(key: String): Long
    fun delete(key: String)
}

data class OutgoingMail(val to: String, val subject: String, val body: String)

/** Sends after the current transaction commits, so a rolled-back sign-up never mails a link. */
interface Mailer {
    fun send(mail: OutgoingMail)
}

/** `security_event` + outbox rows, written in the caller's transaction (02 7.1, 09 7장). */
interface EventLog {
    fun security(payload: AuthSecurityPayload, occurredAt: Instant)
    fun user(payload: AuthUserPayload, version: Long, occurredAt: Instant)
}
