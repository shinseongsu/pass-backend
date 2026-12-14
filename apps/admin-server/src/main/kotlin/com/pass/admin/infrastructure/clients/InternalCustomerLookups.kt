package com.pass.admin.infrastructure.clients

import com.pass.admin.application.port.CustomerLookups
import com.pass.support.internalapi.InternalClients
import org.springframework.stereotype.Component
import org.springframework.web.util.UriUtils

/**
 * 고객 조회 (02 6.3.1): auth, account, trade and broker-virtual read-only admin APIs, signed as `admin-server` with the
 * operator as the signed user. Reads (GET) may be sent once more after a lost connection; the member search is a POST
 * (its email fragment must not be in an address) and is never repeated.
 */
@Component
class InternalCustomerLookups(private val clients: InternalClients) : CustomerLookups {
    override fun searchMembers(conditions: Map<String, Any?>): Map<String, Any?> =
        post("auth-server", "/internal/v1/admin/members/search", conditions)

    override fun member(userId: String) = get("auth-server", "/internal/v1/admin/members/${segment(userId)}")

    override fun memberEmail(userId: String) = get("auth-server", "/internal/v1/admin/members/${segment(userId)}/email")

    override fun accounts(userId: String) = get("account-server", "/internal/v1/admin/accounts", mapOf("userId" to userId))

    override fun ledger(userId: String, accountId: String, query: Map<String, String?>) = get("broker-virtual-server",
        "/internal/v1/broker/admin/accounts/${segment(accountId)}/ledger", query + ("userId" to userId))

    override fun orders(query: Map<String, String?>) = get("trade-server", "/internal/v1/admin/orders", query)

    override fun order(orderId: String, userId: String?) =
        get("trade-server", "/internal/v1/admin/orders/${segment(orderId)}", mapOf("userId" to userId))

    @Suppress("UNCHECKED_CAST")
    private fun get(target: String, path: String, query: Map<String, String?> = emptyMap()): Map<String, Any?> =
        targetCall(target) { clients.forTarget(target).get(path, query, Map::class.java) as Map<String, Any?> }

    @Suppress("UNCHECKED_CAST")
    private fun post(target: String, path: String, body: Any): Map<String, Any?> =
        targetCall(target) { clients.forTarget(target).post(path, body, Map::class.java) as Map<String, Any?> }

    private fun segment(value: String) = UriUtils.encodePathSegment(value, Charsets.UTF_8)
}
