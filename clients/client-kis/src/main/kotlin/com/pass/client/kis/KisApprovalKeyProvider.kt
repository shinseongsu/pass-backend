package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * WebSocket approval key (실시간-000 `POST /oauth2/Approval`). B14: valid 24 hours, used once when a session connects.
 * Kept in memory only and reused for reconnects within its life (06-증권사-연결.md 6-10-3). Never logged.
 */
class KisApprovalKeyProvider(
    private val transport: KisTransport,
    private val log: KisLog,
    private val clock: Clock = Clock.systemUTC(),
) {
    private class Key(val value: String, val issuedAt: Instant)
    private var current: Key? = null

    @Synchronized
    fun approvalKey(environment: InvestEnvironment, credentials: KisCredentials): String {
        current?.takeIf { Duration.between(it.issuedAt, clock.instant()) < REUSE_FOR }?.let { return it.value }
        log.call(environment, KisEndpoint.APPROVAL, "approval.request", "started")
        val body = try {
            // B18:B20: the secret goes in `secretkey` (same value as appsecret).
            transport.exchange(environment, KisEndpoint.APPROVAL, emptyMap(), emptyMap(), mapOf(
                "grant_type" to "client_credentials", "appkey" to credentials.appKey, "secretkey" to credentials.appSecret,
            )).body
        } catch (failure: KisFailure) {
            log.call(environment, KisEndpoint.APPROVAL, "approval.response", "failed", errorClass = failure.kind.name, brokerCode = failure.brokerCode)
            throw failure
        }
        val key = body.text("approval_key")
        if (key.isBlank()) {
            log.call(environment, KisEndpoint.APPROVAL, "approval.response", "failed", errorClass = KisErrorKind.AUTHENTICATION_FAILED.name)
            throw KisFailure(KisErrorKind.AUTHENTICATION_FAILED)
        }
        current = Key(key, clock.instant())
        log.call(environment, KisEndpoint.APPROVAL, "approval.response", "success")
        return key
    }

    /** After the server refuses a key (or a session ends badly) the next connect asks for a new one. */
    @Synchronized
    fun forget() {
        current = null
    }

    private companion object {
        // One hour short of the documented 24 hours, so a reconnect never presents a key about to expire.
        val REUSE_FOR: Duration = Duration.ofHours(23)
    }
}
