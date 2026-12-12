package com.pass.auth.domain

/** Login emails are stored lower-cased; logs only ever see [masked]. */
object EmailAddress {
    const val MAX_LENGTH = 254
    private val shape = Regex("^[^@\\s]{1,64}@[^@\\s]+\\.[^@\\s.]{2,}$")

    /** The normalised address, or null when it is not an email address. */
    fun normalize(raw: String): String? = raw.trim().lowercase().takeIf { it.length <= MAX_LENGTH && shape.matches(it) }

    /** `ab***@example.com`: enough to tell users apart in logs, not enough to contact them (09 11장). */
    fun masked(email: String): String {
        val at = email.indexOf('@')
        if (at < 0) return "***"
        return email.take(minOf(2, at)) + "***" + email.substring(at)
    }
}
