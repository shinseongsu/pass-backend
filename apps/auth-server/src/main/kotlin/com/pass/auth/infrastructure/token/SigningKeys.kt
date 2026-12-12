package com.pass.auth.infrastructure.token

import com.pass.support.authtoken.Ed25519
import com.pass.support.logging.LocalSecretFile
import com.pass.support.logging.field
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.PublicKey
import java.security.interfaces.EdECPrivateKey
import java.security.spec.PKCS8EncodedKeySpec
import java.util.Base64
import org.bouncycastle.crypto.params.Ed25519PrivateKeyParameters
import org.slf4j.LoggerFactory

/** The current signing key plus every public key the gateway should accept (current and, while rotating, previous). */
class SigningKeys(val keyId: String, val privateKey: PrivateKey, val publicKeys: Map<String, PublicKey>) {
    companion object {
        private val log = LoggerFactory.getLogger(SigningKeys::class.java)
        private val keyIdShape = Regex("[A-Za-z0-9-]{1,32}")
        const val LOCAL_FILE = "auth-token-signing-key"
        const val LOCAL_KEY_ID = "local"

        /**
         * `PASS_AUTH_TOKEN_SIGNING_KEY` wins. Without it, only the local and test profiles may use a generated key in
         * `backend/.pass/` (git-ignored); anywhere else the server refuses to start (02-입구-인증-관리.md 10장).
         */
        fun resolve(configured: String, keyId: String, previousKey: String, previousKeyId: String, localAllowed: Boolean): SigningKeys {
            val (pem, id) = when {
                configured.isNotBlank() -> configured to keyId
                localAllowed -> (LocalSecretFile.readOrCreate(LOCAL_FILE, ::generate)
                    ?: error("no signing key and the backend folder was not found")) to keyId.ifBlank { LOCAL_KEY_ID }
                else -> error("PASS_AUTH_TOKEN_SIGNING_KEY is not set; auth-server does not start without a signing key")
            }
            check(keyIdShape.matches(id)) { "PASS_AUTH_TOKEN_KEY_ID must be set with the signing key (1-32 letters, digits or '-')" }
            val private = parsePrivate(pem)
            val keys = linkedMapOf(id to publicOf(private))
            if (previousKey.isNotBlank()) {
                check(keyIdShape.matches(previousKeyId) && previousKeyId != id) { "the previous key needs its own key ID" }
                keys[previousKeyId] = parsePublic(previousKey)
            }
            if (configured.isBlank()) log.atWarn().field("event", "auth.signing_key.local").field("result", "ok").log("auth.signing_key.local")
            return SigningKeys(id, private, keys)
        }

        /** PKCS#8 PEM, base64-encoded as one line (the .env format), or the PEM text itself. */
        private fun parsePrivate(value: String): PrivateKey =
            KeyFactory.getInstance(Ed25519.ALGORITHM).generatePrivate(PKCS8EncodedKeySpec(der(value, "PRIVATE KEY")))

        private fun parsePublic(value: String): PublicKey =
            KeyFactory.getInstance(Ed25519.ALGORITHM).generatePublic(java.security.spec.X509EncodedKeySpec(der(value, "PUBLIC KEY")))

        private fun der(value: String, label: String): ByteArray {
            val text = value.trim().let { if (it.startsWith("-----")) it else String(Base64.getDecoder().decode(it)) }
            val body = text.replace("-----BEGIN $label-----", "").replace("-----END $label-----", "").replace(Regex("\\s"), "")
            return Base64.getDecoder().decode(body)
        }

        // The JDK cannot derive an Ed25519 public key from the private one; BouncyCastle can.
        private fun publicOf(private: PrivateKey): PublicKey {
            val seed = (private as EdECPrivateKey).bytes.orElseThrow()
            return Ed25519.publicKey(Ed25519PrivateKeyParameters(seed, 0).generatePublicKey().encoded)
        }

        private fun generate(): String {
            val pair = KeyPairGenerator.getInstance(Ed25519.ALGORITHM).generateKeyPair()
            val pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(pair.private.encoded) +
                "\n-----END PRIVATE KEY-----\n"
            return Base64.getEncoder().encodeToString(pem.toByteArray())
        }
    }
}
