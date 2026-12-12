package com.pass.auth.domain

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** Random tokens for links, refresh tokens and device keys. Only [hash] is ever stored. */
object OpaqueToken {
    private val random = SecureRandom()

    fun generate(bytes: Int = 32): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(bytes).also(random::nextBytes))

    fun hash(raw: String): String =
        MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }
}
