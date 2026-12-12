package com.pass.auth.domain

import java.net.URLEncoder
import java.nio.ByteBuffer
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * Time-based one-time codes (RFC 6238: HMAC-SHA1, 30-second steps, 6 digits), the format every authenticator app reads.
 * One step either side is accepted for clock drift; the caller makes sure a matched step is used only once.
 */
object Totp {
    const val STEP_SECONDS = 30L
    private const val DIGITS = 6
    private const val SECRET_BYTES = 20
    private val random = SecureRandom()

    fun newSecret(): ByteArray = ByteArray(SECRET_BYTES).also(random::nextBytes)

    fun code(secret: ByteArray, step: Long): String {
        val mac = Mac.getInstance("HmacSHA1").apply { init(SecretKeySpec(secret, "HmacSHA1")) }
        val hash = mac.doFinal(ByteBuffer.allocate(8).putLong(step).array())
        val offset = hash.last().toInt() and 0x0f
        val binary = ((hash[offset].toInt() and 0x7f) shl 24) or ((hash[offset + 1].toInt() and 0xff) shl 16) or
            ((hash[offset + 2].toInt() and 0xff) shl 8) or (hash[offset + 3].toInt() and 0xff)
        return (binary % 1_000_000).toString().padStart(DIGITS, '0')
    }

    /** The step the code belongs to, or null when it matches none of now-1, now, now+1. */
    fun matchingStep(secret: ByteArray, code: String, nowEpochSecond: Long): Long? {
        if (code.length != DIGITS || !code.all(Char::isDigit)) return null
        val now = nowEpochSecond / STEP_SECONDS
        return (now - 1..now + 1).firstOrNull { java.security.MessageDigest.isEqual(code(secret, it).toByteArray(), code.toByteArray()) }
    }

    /** `otpauth://` link that authenticator apps import (as text or a QR code). */
    fun uri(issuer: String, account: String, secret: ByteArray): String {
        val label = URLEncoder.encode("$issuer:$account", Charsets.UTF_8).replace("+", "%20")
        val issuerParam = URLEncoder.encode(issuer, Charsets.UTF_8).replace("+", "%20")
        return "otpauth://totp/$label?secret=${base32(secret)}&issuer=$issuerParam&algorithm=SHA1&digits=$DIGITS&period=$STEP_SECONDS"
    }

    /** RFC 4648 base32 without padding, the secret format apps accept. */
    fun base32(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in bytes) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xff)
            bits += 8
            while (bits >= 5) {
                out.append(alphabet[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) out.append(alphabet[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }
}
