package com.pass.support.authtoken

import com.pass.contracts.internal.auth.Jwk
import java.security.KeyFactory
import java.security.PublicKey
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** Ed25519 public keys as JWKs and back, with the JDK only. */
object Ed25519 {
    const val ALGORITHM = "Ed25519"
    private const val RAW_LENGTH = 32
    // DER prefix of an X.509 SubjectPublicKeyInfo for Ed25519 (OID 1.3.101.112); the raw key follows it.
    private val X509_PREFIX = byteArrayOf(0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00)

    fun publicKey(raw: ByteArray): PublicKey {
        require(raw.size == RAW_LENGTH) { "an Ed25519 public key has $RAW_LENGTH bytes" }
        return KeyFactory.getInstance(ALGORITHM).generatePublic(X509EncodedKeySpec(X509_PREFIX + raw))
    }

    fun raw(key: PublicKey): ByteArray {
        val encoded = key.encoded
        require(key.algorithm in setOf(ALGORITHM, "EdDSA") && encoded.size == X509_PREFIX.size + RAW_LENGTH) { "not an Ed25519 key" }
        return encoded.copyOfRange(X509_PREFIX.size, encoded.size)
    }

    fun toJwk(keyId: String, key: PublicKey): Jwk = Jwk(kid = keyId, x = Base64.getUrlEncoder().withoutPadding().encodeToString(raw(key)))

    /** Null for keys that are not Ed25519 or are malformed; those are skipped, never trusted. */
    fun fromJwk(jwk: Jwk): PublicKey? = runCatching {
        if (jwk.kty != "OKP" || jwk.crv != ALGORITHM) return null
        publicKey(Base64.getUrlDecoder().decode(jwk.x))
    }.getOrNull()
}
