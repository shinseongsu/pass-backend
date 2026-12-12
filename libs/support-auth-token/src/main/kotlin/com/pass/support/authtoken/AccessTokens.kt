package com.pass.support.authtoken

import java.security.PrivateKey
import java.security.PublicKey
import java.security.Signature
import java.util.Base64
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * Compact JWS (JWT) with EdDSA over Ed25519 (RFC 8037). Small on purpose: one algorithm, one key type,
 * and every check the gateway relies on (alg, kid, signature, iss, aud, exp) lives here.
 */
object AccessTokens {
    private const val ALGORITHM = "EdDSA"
    private const val MAX_LENGTH = 4096
    private val mapper = JsonMapper()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val decoder = Base64.getUrlDecoder()

    fun sign(claims: AccessClaims, keyId: String, key: PrivateKey): String {
        val header = linkedMapOf("alg" to ALGORITHM, "kid" to keyId, "typ" to "JWT")
        val body = linkedMapOf<String, Any>(
            "iss" to claims.issuer, "aud" to claims.audience, "sub" to claims.subject, "sid" to claims.sessionId,
            "roles" to claims.roles, "iat" to claims.issuedAt, "exp" to claims.expiresAt, "jti" to claims.tokenId,
        )
        claims.orderUntil?.let { body["ord_until"] = it }
        val input = encode(header) + "." + encode(body)
        val signature = Signature.getInstance(Ed25519.ALGORITHM).apply { initSign(key); update(input.toByteArray()) }.sign()
        return input + "." + encoder.encodeToString(signature)
    }

    /**
     * Checks one token for one [audience]. [keys] maps a key ID to its public key.
     * [nowEpochSecond] is passed in so callers and tests control the clock.
     */
    fun check(token: String, audience: String, keys: (String) -> PublicKey?, nowEpochSecond: Long): TokenCheck {
        if (token.length > MAX_LENGTH) return TokenCheck.Invalid("too_long")
        val parts = token.split('.')
        if (parts.size != 3) return TokenCheck.Invalid("malformed")
        val header = parse(parts[0]) ?: return TokenCheck.Invalid("malformed")
        if (header.path("alg").asString("") != ALGORITHM) return TokenCheck.Invalid("algorithm")
        val keyId = header.path("kid").asString("")
        if (keyId.isEmpty()) return TokenCheck.Invalid("key_id")
        val key = keys(keyId) ?: return TokenCheck.UnknownKey(keyId)
        val signature = runCatching { decoder.decode(parts[2]) }.getOrNull() ?: return TokenCheck.Invalid("malformed")
        val verified = runCatching {
            Signature.getInstance(Ed25519.ALGORITHM).apply { initVerify(key); update("${parts[0]}.${parts[1]}".toByteArray()) }.verify(signature)
        }.getOrDefault(false)
        if (!verified) return TokenCheck.Invalid("signature")
        // Only read the claims once the signature is known to be ours.
        val claims = parse(parts[1])?.let(::claims) ?: return TokenCheck.Invalid("claims")
        return when {
            claims.issuer != TokenAudience.ISSUER -> TokenCheck.Invalid("issuer")
            claims.audience != audience -> TokenCheck.Invalid("audience")
            claims.expiresAt <= nowEpochSecond -> TokenCheck.Expired(claims)
            else -> TokenCheck.Valid(claims)
        }
    }

    private fun encode(value: Any): String = encoder.encodeToString(mapper.writeValueAsBytes(value))

    private fun parse(part: String): JsonNode? = runCatching { mapper.readTree(decoder.decode(part)) }.getOrNull()?.takeIf { it.isObject }

    private fun claims(node: JsonNode): AccessClaims? = runCatching {
        AccessClaims(
            issuer = node.required("iss").asString(),
            audience = node.required("aud").asString(),
            subject = node.required("sub").asString(),
            sessionId = node.required("sid").asString(),
            roles = node.required("roles").let { roles ->
                require(roles.isArray)
                (0 until roles.size()).map { roles.get(it).asString() }
            },
            issuedAt = node.required("iat").asLong(),
            expiresAt = node.required("exp").asLong(),
            tokenId = node.required("jti").asString(),
            orderUntil = node.get("ord_until")?.takeIf { it.isNumber }?.asLong(),
        )
    }.getOrNull()
}
