package com.pass.account.application

/**
 * KIS 키 주인 (사용자 결정 C1, 2026-12-10). `/api/account` shows the balance of the KIS paper account whose keys are in
 * the server's `.env`, so only the users listed in `pass.account.broker-key-owners` (auth user IDs) may read it.
 * Everyone else gets 404 as if the path did not exist. An empty list means nobody (the default).
 */
class BrokerKeyOwners(userIds: Collection<String>) {
    private val owners: Set<String> = userIds.map(String::trim).filter(String::isNotEmpty).toSet()

    fun isOwner(userId: String?): Boolean = userId != null && userId in owners

    val count: Int get() = owners.size
}
