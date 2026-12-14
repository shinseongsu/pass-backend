package com.pass.risk.presentation

import com.pass.contracts.internal.InternalProblem
import com.pass.risk.application.LimitAdminService
import com.pass.risk.application.RiskRequestRefused
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.internalapi.InternalProblems
import jakarta.servlet.http.HttpServletRequest
import java.math.BigDecimal
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/** `value` is a decimal string; null turns the override off. */
data class LimitChangeRequest(val scope: String = "", val limitKey: String = "", val value: String? = null, val reason: String = "")

/**
 * Limits for operators (05 6-9 표, 02 6.3): admin-server only (allow list `/internal/v1/admin/...`). The operator is the
 * signed user admin forwards. Values travel as decimal strings like every amount in the internal API.
 */
@RestController
class AdminLimitController(private val limits: LimitAdminService) {
    @GetMapping("/internal/v1/admin/risk/limits")
    fun table(): Map<String, Any> {
        val table = limits.table()
        return linkedMapOf(
            "provisional" to table.provisional,
            "keys" to table.keys,
            "defaults" to table.defaults.entries.associate { (market, value) -> market.name to LimitViews.of(value) },
            "overrides" to table.overrides.map {
                linkedMapOf("scope" to it.scope, "limitKey" to it.key, "value" to it.value.stripTrailingZeros().toPlainString(),
                    "enabled" to it.enabled, "version" to it.version, "updatedAt" to it.updatedAt.toString())
            },
        )
    }

    @PutMapping("/internal/v1/admin/risk/limits")
    fun change(@RequestBody body: LimitChangeRequest, request: HttpServletRequest): Map<String, Any?> {
        val value = body.value?.let { it.trim().toBigDecimalOrNull() ?: throw RiskRequestRefused(400, "LIMIT_VALUE_INVALID") }
        val change = limits.change(body.scope, body.limitKey, value, body.reason.trim(),
            request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?)
        return linkedMapOf("scope" to change.scope, "limitKey" to change.key, "before" to change.before?.plain(),
            "after" to change.after?.plain(), "version" to change.version)
    }

    @ExceptionHandler(RiskRequestRefused::class)
    fun refused(failure: RiskRequestRefused): ResponseEntity<InternalProblem> = InternalProblems.response(failure.status, failure.code)

    private fun BigDecimal.plain() = stripTrailingZeros().toPlainString()
}
