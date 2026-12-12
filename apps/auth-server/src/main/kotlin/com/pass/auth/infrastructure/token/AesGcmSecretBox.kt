package com.pass.auth.infrastructure.token

import com.pass.auth.application.port.SecretBox
import com.pass.support.logging.LocalSecretFile
import com.pass.support.logging.field
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.slf4j.LoggerFactory

/** AES-256-GCM; stored as 12-byte IV + ciphertext + 16-byte tag. The key is `PASS_AUTH_TOTP_KEY` (09 16장). */
class AesGcmSecretBox(private val key: ByteArray) : SecretBox {
    private val random = SecureRandom()

    init {
        require(key.size == KEY_BYTES) { "PASS_AUTH_TOTP_KEY must be 32 bytes (base64)" }
    }

    override fun seal(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv)) }
        return iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION).apply {
            init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        }
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_BYTES = 32
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        /** The configured key, or for local and test runs a generated one in `backend/.pass/` (git-ignored). */
        fun resolve(configured: String, localAllowed: Boolean): AesGcmSecretBox {
            if (configured.isNotBlank()) return AesGcmSecretBox(Base64.getDecoder().decode(configured.trim()))
            check(localAllowed) { "PASS_AUTH_TOTP_KEY is not set; auth-server does not start without it outside local/test" }
            val local = LocalSecretFile.readOrCreate("auth-totp-key", {
                Base64.getEncoder().encodeToString(ByteArray(KEY_BYTES).also(SecureRandom()::nextBytes))
            }) ?: error("no PASS_AUTH_TOTP_KEY and the backend folder was not found")
            LoggerFactory.getLogger(AesGcmSecretBox::class.java).atWarn().field("event", "auth.totp_key.local").field("result", "ok").log("auth.totp_key.local")
            return AesGcmSecretBox(Base64.getDecoder().decode(local))
        }
    }
}
