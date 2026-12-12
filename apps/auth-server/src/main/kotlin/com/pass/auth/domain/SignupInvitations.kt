package com.pass.auth.domain

/**
 * 초대한 사용자만 가입 (결정 B1, 2026-12-10). Entries are whole addresses (`kim@example.com`) or a whole domain
 * (`@example.com`), compared lower-cased. An empty list lets nobody in: a deployment without the setting is closed.
 * Only new accounts are checked; people who already have one keep logging in.
 */
class SignupInvitations(entries: Collection<String>) {
    private val addresses: Set<String>
    private val domains: Set<String>

    init {
        val clean = entries.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        domains = clean.filter { it.startsWith("@") && it.length > 1 }.map { it.drop(1) }.toSet()
        addresses = clean.filter { !it.startsWith("@") }.mapNotNull(EmailAddress::normalize).toSet()
    }

    /** [email] must already be normalised ([EmailAddress.normalize]). Null (no address) is never invited. */
    fun invited(email: String?): Boolean = email != null && (email in addresses || email.substringAfterLast('@') in domains)

    val size: Int get() = addresses.size + domains.size
}
