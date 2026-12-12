package com.pass.support.authtoken

import java.security.KeyPairGenerator
import java.util.Base64
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AccessTokensTest {
    private val pair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val other = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()
    private val claims = AccessClaims(TokenAudience.ISSUER, TokenAudience.USER, "user-1", "sid-1", listOf("USER"), 1000, 1600, "jti-1")
    private val keys = { kid: String -> if (kid == "k1") pair.public else null }

    @Test
    fun `a token signed by the key verifies and keeps its claims`() {
        val token = AccessTokens.sign(claims.copy(orderUntil = 2000), "k1", pair.private)

        val check = AccessTokens.check(token, TokenAudience.USER, keys, 1599)

        assertThat(check).isEqualTo(TokenCheck.Valid(claims.copy(orderUntil = 2000)))
    }

    @Test
    fun `expiry, audience and unknown keys are told apart`() {
        val token = AccessTokens.sign(claims, "k1", pair.private)

        assertThat(AccessTokens.check(token, TokenAudience.USER, keys, 1600)).isEqualTo(TokenCheck.Expired(claims))
        assertThat(AccessTokens.check(token, TokenAudience.ADMIN, keys, 1000)).isEqualTo(TokenCheck.Invalid("audience"))
        assertThat(AccessTokens.check(AccessTokens.sign(claims, "k9", pair.private), TokenAudience.USER, keys, 1000))
            .isEqualTo(TokenCheck.UnknownKey("k9"))
    }

    @Test
    fun `a token signed by another key or edited is refused`() {
        val forged = AccessTokens.sign(claims, "k1", other.private)
        val token = AccessTokens.sign(claims, "k1", pair.private)
        val parts = token.split('.')
        val body = String(Base64.getUrlDecoder().decode(parts[1])).replace("user-1", "user-2")
        val edited = parts[0] + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(body.toByteArray()) + "." + parts[2]

        assertThat(AccessTokens.check(forged, TokenAudience.USER, keys, 1000)).isEqualTo(TokenCheck.Invalid("signature"))
        assertThat(AccessTokens.check(edited, TokenAudience.USER, keys, 1000)).isEqualTo(TokenCheck.Invalid("signature"))
    }

    @Test
    fun `other algorithms and garbage are refused before any key is used`() {
        val none = Base64.getUrlEncoder().withoutPadding().encodeToString("""{"alg":"none","kid":"k1"}""".toByteArray())
        val token = AccessTokens.sign(claims, "k1", pair.private)

        assertThat(AccessTokens.check(none + "." + token.split('.')[1] + ".", TokenAudience.USER, keys, 1000)).isEqualTo(TokenCheck.Invalid("algorithm"))
        assertThat(AccessTokens.check("abc", TokenAudience.USER, keys, 1000)).isEqualTo(TokenCheck.Invalid("malformed"))
        assertThat(AccessTokens.check("a.b.c", TokenAudience.USER, keys, 1000)).isEqualTo(TokenCheck.Invalid("malformed"))
    }

    @Test
    fun `public keys survive the JWK round trip`() {
        val jwk = Ed25519.toJwk("k1", pair.public)

        assertThat(Ed25519.fromJwk(jwk)).isEqualTo(pair.public)
        assertThat(Ed25519.fromJwk(jwk.copy(crv = "X25519"))).isNull()
        assertThat(Ed25519.fromJwk(jwk.copy(x = "short"))).isNull()
    }
}
