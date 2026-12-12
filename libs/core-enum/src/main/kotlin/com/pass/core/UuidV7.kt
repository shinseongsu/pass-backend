package com.pass.core

import java.security.SecureRandom
import java.util.UUID

// Time-ordered IDs made by the app, never by the database (_공통규칙.md 2장: Vitess-safe identifiers).
object UuidV7 {
    private val random = SecureRandom()

    fun next(nowMillis: Long = System.currentTimeMillis()): UUID {
        val bytes = ByteArray(16).also(random::nextBytes)
        for (i in 0 until 6) bytes[i] = (nowMillis ushr (40 - 8 * i)).toByte()
        bytes[6] = ((bytes[6].toInt() and 0x0f) or 0x70).toByte()
        bytes[8] = ((bytes[8].toInt() and 0x3f) or 0x80).toByte()
        val msb = (0 until 8).fold(0L) { acc, i -> (acc shl 8) or (bytes[i].toLong() and 0xff) }
        val lsb = (8 until 16).fold(0L) { acc, i -> (acc shl 8) or (bytes[i].toLong() and 0xff) }
        return UUID(msb, lsb)
    }
}
