package com.pass.support.internalapi

import com.pass.support.logging.field
import com.pass.support.logging.LocalSecretFile
import java.nio.file.Path
import java.security.SecureRandom
import java.util.Base64
import org.slf4j.LoggerFactory

/**
 * The shared key for server-to-server signatures. The key itself is never logged.
 * PASS_INTERNAL_API_SECRET wins. Without it, every local server shares one generated file,
 * `backend/.pass/internal-api-secret` (git-ignored), so local development works without a new .env value.
 */
class InternalSecret(val key: ByteArray) {
    companion object {
        private val log = LoggerFactory.getLogger(InternalSecret::class.java)
        private const val MIN_BYTES = 32

        fun resolve(configured: String, start: Path = Path.of(System.getProperty("user.dir"))): InternalSecret {
            if (configured.isNotBlank()) return InternalSecret(decode(configured, "PASS_INTERNAL_API_SECRET"))
            val local = LocalSecretFile.readOrCreate(FILE_NAME, ::generate, start)
                ?: error("PASS_INTERNAL_API_SECRET is not set and the backend folder was not found for a local key file")
            log.atWarn().field("event", "internal.secret.local").field("result", "ok")
                .log("internal.secret.local")
            return InternalSecret(decode(local, FILE_NAME))
        }

        private fun decode(value: String, source: String): ByteArray {
            val bytes = runCatching { Base64.getDecoder().decode(value) }
                .recoverCatching { Base64.getUrlDecoder().decode(value) }
                .getOrElse { error("$source must be base64") }
            check(bytes.size >= MIN_BYTES) { "$source must hold at least $MIN_BYTES bytes" }
            return bytes
        }

        private const val FILE_NAME = "internal-api-secret"

        private fun generate(): String = Base64.getEncoder().encodeToString(ByteArray(MIN_BYTES).also(SecureRandom()::nextBytes))
    }
}
