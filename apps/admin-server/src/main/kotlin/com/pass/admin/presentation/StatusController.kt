package com.pass.admin.presentation

import com.pass.admin.application.port.AdminTargets
import com.pass.admin.application.AdminQueryService
import com.pass.admin.domain.ChainedLine
import com.pass.admin.application.AdminProperties
import java.time.Instant
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Reads for the admin screen (02 6.3): connections, the KIS paper balance, quotes health, links and the audit log. */
@RestController
class StatusController(private val targets: AdminTargets, private val queries: AdminQueryService, private val properties: AdminProperties) {
    @GetMapping("/admin/v1/brokers")
    fun brokers(): Map<String, Any> = mapOf("brokers" to targets.brokerHealth())

    /** 서버 `.env`의 KIS 모의계좌 잔고 (kr-demo·us-demo only; live environments are never listed by broker-kis). */
    @GetMapping("/admin/v1/brokers/kis/balance")
    fun kisBalance(@RequestParam(defaultValue = "kr-demo") environment: String): Any =
        targets.kisBalance(Operators.oneOf(environment, setOf("kr-demo", "us-demo"), "ENVIRONMENT_INVALID"))

    @GetMapping("/admin/v1/market")
    fun market(): Any = targets.marketStatus()

    @GetMapping("/admin/v1/links")
    fun links(): Map<String, Any> = mapOf("links" to properties.links)

    @GetMapping("/admin/v1/audit")
    fun audit(
        @RequestParam(required = false) from: Instant?,
        @RequestParam(required = false) to: Instant?,
        @RequestParam(required = false) action: String?,
        @RequestParam(defaultValue = "100") limit: Int,
    ): Map<String, Any> = mapOf("lines" to queries.auditLines(from, to, action, limit).map(::view))

    private fun view(stored: ChainedLine): Map<String, Any?> = with(stored.line) {
        linkedMapOf("id" to stored.id, "operationId" to operationId, "phase" to phase.name, "action" to action,
            "actorOperatorId" to actorOperatorId, "targetServer" to targetServer, "targetId" to targetId, "reason" to reason,
            "request" to request, "after" to after, "result" to result.name, "errorCode" to errorCode, "stepUp" to stepUp,
            "clientIpMasked" to clientIpMasked, "traceId" to traceId, "occurredAt" to occurredAt.toString(), "rowHash" to stored.rowHash.take(12))
    }

}
