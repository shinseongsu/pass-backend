package com.pass.auth.infrastructure.oauth

import java.security.KeyFactory
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.PKCS8EncodedKeySpec
import java.time.Instant
import java.util.Base64
import tools.jackson.databind.json.JsonMapper

/**
 * Apple's client secret: an ES256 JWT signed with the .p8 key (header `kid`; claims `iss`=team ID,
 * `iat`, `exp`, `aud`=https://appleid.apple.com, `sub`=service ID). Made fresh for each login, valid 5 minutes.
 * The claim set follows Apple's "Creating a client secret"; 09 14장 lists it to re-check when the key is issued.
 */
class AppleClientSecret(private val settings: OidcSettings.Provider, private val mapper: JsonMapper) {
    private val key: PrivateKey by lazy {
        val text = settings.apple.privateKey.trim().let { if (it.startsWith("-----")) it else String(Base64.getDecoder().decode(it)) }
        val der = Base64.getDecoder().decode(text.replace(Regex("-----[A-Z ]+-----|\\s"), ""))
        KeyFactory.getInstance("EC").generatePrivate(PKCS8EncodedKeySpec(der))
    }

    fun create(now: Instant): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString(mapper.writeValueAsBytes(mapOf("alg" to "ES256", "kid" to settings.apple.keyId)))
        val claims = encoder.encodeToString(mapper.writeValueAsBytes(mapOf(
            "iss" to settings.apple.teamId, "iat" to now.epochSecond, "exp" to now.epochSecond + LIFETIME_SECONDS,
            "aud" to "https://appleid.apple.com", "sub" to settings.clientId,
        )))
        val input = "$header.$claims"
        // JWS wants the raw r||s form, which the JDK gives with the P1363 variant.
        val signature = Signature.getInstance("SHA256withECDSAinP1363Format").apply { initSign(key); update(input.toByteArray()) }.sign()
        return "$input.${encoder.encodeToString(signature)}"
    }

    private companion object {
        const val LIFETIME_SECONDS = 300L
    }
}
