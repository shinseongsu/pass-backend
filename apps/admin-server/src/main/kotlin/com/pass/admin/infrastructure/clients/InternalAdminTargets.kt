package com.pass.admin.infrastructure.clients

import com.pass.admin.application.port.AdminTargets
import com.pass.admin.application.port.TargetFailure
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.InternalFailureKind
import java.util.concurrent.Executors
import org.slf4j.MDC
import org.springframework.stereotype.Component
import org.springframework.web.util.UriUtils

/**
 * Each server's admin API (02 6.3 오른쪽 열), signed as `admin-server`; the operator ID travels as the signed user. Writes
 * are never retried (InternalClient). Failures become [TargetFailure]; a 401/403 from a target means our own call table
 * is wrong, so it is a FAILED call, not the operator's refusal.
 */
@Component
class InternalAdminTargets(private val clients: InternalClients, private val health: HealthClients) : AdminTargets {
    override fun killSwitch(): Any = get("risk-server", "/internal/v1/admin/risk/kill-switch")

    override fun killSwitchOn(scope: String, reason: String) =
        post("risk-server", "/internal/v1/admin/risk/kill-switch/on", mapOf("scope" to scope, "reason" to reason))

    override fun killSwitchRelease(scope: String, reason: String, expectedVersion: Long) = post("risk-server",
        "/internal/v1/admin/risk/kill-switch/release", mapOf("scope" to scope, "reason" to reason, "expectedVersion" to expectedVersion))

    override fun limits(): Any = get("risk-server", "/internal/v1/admin/risk/limits")

    @Suppress("UNCHECKED_CAST")
    override fun changeLimit(scope: String, limitKey: String, value: String?, reason: String): Map<String, Any?> = call("risk-server") {
        clients.forTarget("risk-server").put("/internal/v1/admin/risk/limits",
            mapOf("scope" to scope, "limitKey" to limitKey, "value" to value, "reason" to reason), Map::class.java) as Map<String, Any?>
    }

    @Suppress("UNCHECKED_CAST")
    override fun unknownOrders(): Map<String, Any?> = get("trade-server", "/internal/v1/admin/orders/unknown") as Map<String, Any?>

    override fun recheck(orderId: String) = post("trade-server", "/internal/v1/admin/orders/${segment(orderId)}/recheck", emptyMap<String, Any>())

    override fun ledgerHolds(): Any = get("broker-virtual-server", "/internal/v1/broker/admin/holds")

    override fun ledgerCheck(market: String) =
        post("broker-virtual-server", "/internal/v1/broker/admin/ledger-check?market=${segment(market)}", emptyMap<String, Any>())

    override fun releaseHold(accountId: String) =
        post("broker-virtual-server", "/internal/v1/broker/admin/accounts/${segment(accountId)}/release-hold", emptyMap<String, Any>())

    override fun premarket(market: String) =
        post("instrument-server", "/internal/v1/admin/premarket/${segment(market)}", emptyMap<String, Any>())

    override fun marketStatus(): Any = get("market-server", "/internal/v1/admin/market/status")

    /** All five at once on virtual threads, 2 s each without retry (아키텍처 Q-1); the trace and operator go along. */
    override fun brokerHealth(): List<Map<String, Any?>> {
        val context = MDC.getCopyOfContextMap()
        return Executors.newVirtualThreadPerTaskExecutor().use { pool ->
            BROKERS.map { server -> pool.submit<Map<String, Any?>> { context?.let(MDC::setContextMap); oneHealth(server) } }.map { it.get() }
        }
    }

    private fun oneHealth(server: String): Map<String, Any?> = try {
        @Suppress("UNCHECKED_CAST")
        val answer = call(server) { health.clients.forTarget(server).get("/internal/v1/broker/health", emptyMap(), Any::class.java) } as Map<String, Any?>
        linkedMapOf<String, Any?>("server" to server) + answer + ("status" to status(answer))
    } catch (failure: TargetFailure) {
        linkedMapOf("server" to server, "status" to "UNREACHABLE", "failure" to failure.kind.name)
    }

    @Suppress("UNCHECKED_CAST")
    override fun kisBalance(environment: String): Any {
        val accounts = get("broker-kis-server", "/internal/v1/broker/accounts") as Map<String, Any?>
        val account = (accounts["accounts"] as? List<Map<String, Any?>>).orEmpty().firstOrNull { it["environment"] == environment }
            ?: throw TargetFailure(TargetFailure.Kind.REJECTED, "broker-kis-server", 404, "ACCOUNT_NOT_FOUND")
        return get("broker-kis-server", "/internal/v1/broker/accounts/${segment(account["accountId"].toString())}/balance",
            mapOf("environment" to environment))
    }

    override fun strategies(): Any = get("strategy-server", "/internal/v1/admin/strategies", mapOf("limit" to "200"))

    override fun strategyRuns(): Any = get("strategy-server", "/internal/v1/admin/strategies/runs", mapOf("limit" to "100"))

    override fun disableStrategy(strategyId: String) =
        post("strategy-server", "/internal/v1/admin/strategies/${segment(strategyId)}/disable", emptyMap<String, Any>())

    override fun corporateActions(): Any = get("corporate-action-server", "/internal/v1/admin/corporate-actions", mapOf("limit" to "100"))

    override fun confirmCorporateAction(actionId: String, payDate: String?) = post("corporate-action-server",
        "/internal/v1/admin/corporate-actions/${segment(actionId)}/confirm", mapOf("payDate" to payDate))

    override fun holdCorporateAction(actionId: String, reason: String) = post("corporate-action-server",
        "/internal/v1/admin/corporate-actions/${segment(actionId)}/hold", mapOf("reason" to reason))

    override fun runCorporateActions() = post("corporate-action-server", "/internal/v1/admin/corporate-actions/run", emptyMap<String, Any>())

    override fun insightSources(): Any = get("insight-server", "/internal/v1/admin/insight/sources")

    override fun runInsightSource(code: String) = post("insight-server", "/internal/v1/admin/insight/sources/${segment(code)}/run", emptyMap<String, Any>())

    override fun reindexInsight() = post("insight-server", "/internal/v1/admin/insight/reindex", emptyMap<String, Any>())

    private fun get(target: String, path: String, query: Map<String, String?> = emptyMap()): Any =
        call(target) { clients.forTarget(target).get(path, query, Any::class.java) }

    @Suppress("UNCHECKED_CAST")
    private fun post(target: String, path: String, body: Any): Map<String, Any?> =
        call(target) { clients.forTarget(target).post(path, body, Map::class.java) as Map<String, Any?> }

    private fun <T> call(target: String, block: () -> T): T = try { block() } catch (failure: InternalCallFailure) {
        val status = failure.status
        val kind = when {
            failure.kind == InternalFailureKind.NOT_SENT -> TargetFailure.Kind.NOT_SENT
            failure.kind == InternalFailureKind.UNKNOWN -> TargetFailure.Kind.UNKNOWN
            failure.kind == InternalFailureKind.REJECTED && status != 401 && status != 403 -> TargetFailure.Kind.REJECTED
            failure.kind == InternalFailureKind.RATE_LIMITED -> TargetFailure.Kind.REJECTED
            else -> TargetFailure.Kind.FAILED
        }
        throw TargetFailure(kind, target, status, failure.problem?.code)
    }

    /**
     * One word per server: its own `status`, else the worst of its environments (broker-kis answers per environment), else
     * UP — the read-only quote servers answer without a status, and answering is what they can say.
     */
    @Suppress("UNCHECKED_CAST")
    private fun status(answer: Map<String, Any?>): String {
        (answer["status"] as? String)?.let { return it }
        val each = (answer["environments"] as? List<Map<String, Any?>>).orEmpty().mapNotNull { it["status"] as? String }
        return each.firstOrNull { it != "UP" } ?: "UP"
    }

    private fun segment(value: String) = UriUtils.encodePathSegment(value, Charsets.UTF_8)

    private companion object {
        val BROKERS = listOf("broker-kis-server", "broker-virtual-server", "broker-toss-server", "broker-upbit-server", "broker-bithumb-server")
    }
}
