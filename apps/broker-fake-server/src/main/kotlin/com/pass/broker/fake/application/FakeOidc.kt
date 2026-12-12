package com.pass.broker.fake.application

import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/**
 * A local stand-in for a social login provider (OpenID Connect), so the social buttons can be tried before real
 * provider apps are registered (09-회원-가상계좌.md 14장). Approves everyone as the person typed on its page.
 * Keys live in memory and change on every start. Never deployed.
 */
@Component
class FakeOidc(private val mapper: JsonMapper) {
    data class Grant(val clientId: String, val subject: String, val name: String, val nonce: String, val challenge: String?)

    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    private val grants = ConcurrentHashMap<String, Grant>()

    fun approve(grant: Grant): String = UUID.randomUUID().toString().also { grants[it] = grant }

    /** The ID token for a code, or null when the code is unknown, used, or the PKCE verifier does not match. */
    fun exchange(code: String, clientId: String, verifier: String?, issuer: String): String? {
        val grant = grants.remove(code)?.takeIf { it.clientId == clientId } ?: return null
        if (grant.challenge != null && grant.challenge != encoder.encodeToString(sha256(verifier.orEmpty()))) return null
        val now = System.currentTimeMillis() / 1000
        val header = encode(mapOf("alg" to "RS256", "kid" to KEY_ID))
        val claims = encode(mapOf("iss" to issuer, "aud" to clientId, "sub" to grant.subject, "nonce" to grant.nonce,
            "iat" to now, "exp" to now + 300, "nickname" to grant.name,
            "email" to "${grant.subject}@fake-social.local", "email_verified" to true))
        val signature = Signature.getInstance("SHA256withRSA").apply { initSign(keys.private); update("$header.$claims".toByteArray()) }.sign()
        return "$header.$claims.${encoder.encodeToString(signature)}"
    }

    fun jwks(): Map<String, Any> {
        val key = keys.public as RSAPublicKey
        return mapOf("keys" to listOf(mapOf("kty" to "RSA", "kid" to KEY_ID, "use" to "sig", "alg" to "RS256",
            "n" to encoder.encodeToString(unsigned(key.modulus.toByteArray())), "e" to encoder.encodeToString(unsigned(key.publicExponent.toByteArray())))))
    }

    private fun encode(value: Any) = encoder.encodeToString(mapper.writeValueAsBytes(value))

    private fun sha256(value: String) = MessageDigest.getInstance("SHA-256").digest(value.toByteArray())

    private fun unsigned(bytes: ByteArray) = if (bytes[0] == 0.toByte()) bytes.copyOfRange(1, bytes.size) else bytes

    private companion object {
        const val KEY_ID = "fake-1"
    }
}
