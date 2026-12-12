package com.pass.support.internalapi

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object InternalHeaders {
    /** Prefix of every internal header. The gateway removes any that arrive from outside. */
    const val PREFIX = "X-Pass-"
    const val CALLER = "X-Pass-Caller"
    const val TIMESTAMP = "X-Pass-Timestamp"
    const val SIGNATURE = "X-Pass-Signature"
    const val USER_ID = "X-Pass-User-Id"
}

/** base64url(HMAC-SHA256(key, caller \n timestamp \n METHOD \n path?query \n sha256hex(body) [\n userId])). */
object InternalSignature {
    fun sign(key: ByteArray, caller: String, timestamp: Long, method: String, pathAndQuery: String, body: ByteArray, userId: String?): String {
        val lines = listOf(caller, timestamp.toString(), method.uppercase(), pathAndQuery, sha256Hex(body)) + listOfNotNull(userId)
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(mac.doFinal(lines.joinToString("\n").toByteArray()))
    }

    fun matches(expected: String, actual: String): Boolean =
        MessageDigest.isEqual(expected.toByteArray(), actual.toByteArray())

    private fun sha256Hex(body: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }
}
