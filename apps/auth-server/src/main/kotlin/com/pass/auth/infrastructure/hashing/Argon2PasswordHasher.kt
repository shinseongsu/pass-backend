package com.pass.auth.infrastructure.hashing

import com.pass.auth.application.port.PasswordHasher
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder
import org.springframework.stereotype.Component

/**
 * Argon2id: 64 MB memory, 3 iterations, parallelism 1, 16-byte salt, 32-byte hash (02-입구-인증-관리.md 6.2).
 * The encoded string carries its own salt and settings, so they can be raised later without breaking old hashes.
 */
@Component
class Argon2PasswordHasher : PasswordHasher {
    private val encoder = Argon2PasswordEncoder(SALT_BYTES, HASH_BYTES, PARALLELISM, MEMORY_KB, ITERATIONS)
    // A real hash of a random value, so a missing account costs exactly one verification too.
    private val decoy: String = encoder.encode(java.util.UUID.randomUUID().toString())!!

    override fun hash(raw: String): String = encoder.encode(raw)!!

    override fun matches(raw: String, hash: String): Boolean = encoder.matches(raw, hash)

    override fun burn(raw: String) {
        encoder.matches(raw, decoy)
    }

    private companion object {
        const val SALT_BYTES = 16
        const val HASH_BYTES = 32
        const val PARALLELISM = 1
        const val MEMORY_KB = 65_536
        const val ITERATIONS = 3
    }
}
