package com.pass.auth.application

import com.pass.auth.application.port.Counters
import com.pass.auth.application.port.EmailTokens
import com.pass.auth.application.port.Mailer
import com.pass.auth.application.port.OutgoingMail
import com.pass.auth.domain.EmailToken
import com.pass.auth.domain.EmailTokenPurpose
import com.pass.auth.domain.OpaqueToken
import com.pass.core.UuidV7
import java.time.Duration
import java.time.Instant
import org.springframework.stereotype.Component

/**
 * Issues one-time mail links and consumes them. A new link retires the older ones of the same purpose.
 * Per-user mail limit (09 5장 `auth:mail:rate:{userId}`): over the limit nothing is sent, and the caller's
 * answer stays the same, so the limit cannot be used to learn whether an address is registered.
 */
@Component
class EmailLinkService(
    private val tokens: EmailTokens,
    private val counters: Counters,
    private val mailer: Mailer,
    private val settings: AuthSettings,
) {
    fun send(userId: String, purpose: EmailTokenPurpose, now: Instant, mail: (token: String) -> OutgoingMail): Boolean {
        if (!allowed(userId)) return false
        tokens.retireOpen(userId, purpose, now)
        val raw = OpaqueToken.generate()
        tokens.save(EmailToken(UuidV7.next().toString(), userId, purpose, OpaqueToken.hash(raw), now.plus(purpose.lifetime)))
        mailer.send(mail(raw))
        return true
    }

    /** A mail without a link (e.g. "already registered"), under the same per-user limit. */
    fun notify(userId: String, mail: OutgoingMail): Boolean {
        if (!allowed(userId)) return false
        mailer.send(mail)
        return true
    }

    /** The token if it is valid for [purpose], marked as used. */
    fun consume(raw: String, purpose: EmailTokenPurpose, now: Instant): EmailToken {
        if (raw.isBlank() || raw.length > MAX_TOKEN_LENGTH) throw AuthFailure.tokenInvalid()
        val token = tokens.byHash(OpaqueToken.hash(raw))?.takeIf { it.purpose == purpose && it.usable(now) }
            ?: throw AuthFailure.tokenInvalid()
        token.use(now)
        tokens.save(token)
        return token
    }

    private fun allowed(userId: String): Boolean {
        val sent = counters.increment("auth:mail:rate:$userId", Duration.ofHours(1))
        if (sent <= settings.mail.perUserPerHour) return true
        AuthLog.event("auth.mail.limited", "skipped", fields = arrayOf("userId" to userId))
        return false
    }

    private companion object {
        const val MAX_TOKEN_LENGTH = 128
    }
}
