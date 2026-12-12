package com.pass.auth.infrastructure.oauth

import java.security.PublicKey
import java.security.Signature
import java.util.Base64
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class IdTokenRejected(val reason: String) : RuntimeException("id token rejected: $reason", null, false, false)

/** Checks an OpenID Connect ID token (RS256): signature, `iss`, `aud`, `exp`, `nonce` (09 6.1 rule 2). */
object IdTokens {
    private const val SKEW_SECONDS = 60L
    private val decoder = Base64.getUrlDecoder()

    fun verify(
        token: String, mapper: JsonMapper, key: (String) -> PublicKey?,
        issuers: List<String>, audience: String, nonce: String, nowEpochSecond: Long,
    ): JsonNode {
        val parts = token.split('.')
        if (parts.size != 3) throw IdTokenRejected("malformed")
        val header = runCatching { mapper.readTree(decoder.decode(parts[0])) }.getOrNull() ?: throw IdTokenRejected("malformed")
        if (header.path("alg").asString("") != "RS256") throw IdTokenRejected("algorithm")
        val publicKey = key(header.path("kid").asString("")) ?: throw IdTokenRejected("key")
        val valid = runCatching {
            Signature.getInstance("SHA256withRSA").apply { initVerify(publicKey); update("${parts[0]}.${parts[1]}".toByteArray()) }
                .verify(decoder.decode(parts[2]))
        }.getOrDefault(false)
        if (!valid) throw IdTokenRejected("signature")
        val claims = runCatching { mapper.readTree(decoder.decode(parts[1])) }.getOrNull() ?: throw IdTokenRejected("claims")
        val aud = claims.path("aud")
        val audiences = if (aud.isArray) (0 until aud.size()).map { aud.get(it).asString() } else listOf(aud.asString(""))
        when {
            claims.path("iss").asString("") !in issuers -> throw IdTokenRejected("issuer")
            audience !in audiences -> throw IdTokenRejected("audience")
            claims.path("exp").asLong(0) + SKEW_SECONDS < nowEpochSecond -> throw IdTokenRejected("expired")
            claims.path("nonce").asString("") != nonce -> throw IdTokenRejected("nonce")
            claims.path("sub").asString("").isBlank() -> throw IdTokenRejected("subject")
        }
        return claims
    }
}
