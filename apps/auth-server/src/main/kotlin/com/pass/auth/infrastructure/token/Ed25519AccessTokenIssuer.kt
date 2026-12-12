package com.pass.auth.infrastructure.token

import com.pass.auth.application.AuthSettings
import com.pass.auth.application.port.AccessTokenIssuer
import com.pass.auth.application.port.IssuedToken
import com.pass.contracts.internal.auth.JwkSet
import com.pass.core.UuidV7
import com.pass.support.authtoken.AccessClaims
import com.pass.support.authtoken.AccessTokens
import com.pass.support.authtoken.Ed25519
import com.pass.support.authtoken.TokenAudience
import com.pass.support.authtoken.TokenCheck
import java.time.Instant
import org.springframework.stereotype.Component

/** Access tokens: EdDSA, 10 minutes, `aud=pass-user` (customers) or `pass-admin` (operators) (02 6.2, 09 16장). */
@Component
class Ed25519AccessTokenIssuer(private val keys: SigningKeys, private val settings: AuthSettings) : AccessTokenIssuer {
    override fun issue(userId: String, sessionId: String, roles: List<String>, now: Instant, audience: String): IssuedToken {
        val expiresAt = now.plus(settings.token.accessTtl)
        val claims = AccessClaims(TokenAudience.ISSUER, audience, userId, sessionId, roles,
            now.epochSecond, expiresAt.epochSecond, UuidV7.next(now.toEpochMilli()).toString())
        return IssuedToken(AccessTokens.sign(claims, keys.keyId, keys.privateKey), Instant.ofEpochSecond(expiresAt.epochSecond))
    }

    override fun check(token: String, now: Instant, audience: String): TokenCheck =
        AccessTokens.check(token, audience, keys.publicKeys::get, now.epochSecond)

    override fun jwks(): JwkSet = JwkSet(keys.publicKeys.map { (id, key) -> Ed25519.toJwk(id, key) })
}
