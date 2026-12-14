package com.pass.admin.presentation

import com.pass.admin.application.AdminCommand
import com.pass.admin.application.AdminCommandService
import com.pass.admin.application.port.AdminTargets
import com.pass.admin.domain.AdminAction
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

data class KillSwitchOn(val scope: String = "GLOBAL", val reason: String = "")

data class KillSwitchOff(val scope: String = "GLOBAL", val reason: String = "", val expectedVersion: Long? = null, val otp: String? = null)

data class LimitUpdate(val scope: String = "", val limitKey: String = "", val value: String? = null, val reason: String = "", val otp: String? = null)

/**
 * 긴급 정지와 한도 (02 6.3, 05 6-9). On = reason only; off = OTP again and only at the version the screen read; every limit
 * change = OTP again. Each action leaves two audit lines (AdminCommandService).
 */
@RestController
class RiskAdminController(private val commands: AdminCommandService, private val targets: AdminTargets,
                          private val queries: com.pass.admin.application.AdminQueryService) {
    /** The switches and how many orders are still UNKNOWN (shown before turning off; it does not block, 05 6-9). */
    @GetMapping("/admin/v1/kill-switch")
    fun killSwitch(): Map<String, Any?> = queries.killSwitchBoard()

    @PostMapping("/admin/v1/kill-switch/on")
    fun on(@RequestBody body: KillSwitchOn, request: HttpServletRequest): Map<String, Any?> {
        val scope = Operators.oneOf(body.scope, SCOPES, "SCOPE_INVALID")
        val command = command(request, AdminAction.KILL_SWITCH_ON, body.reason, scope, mapOf("scope" to scope), null)
        return Operators.answer(commands.run(command) { targets.killSwitchOn(scope, body.reason.trim()) })
    }

    @PostMapping("/admin/v1/kill-switch/off")
    fun off(@RequestBody body: KillSwitchOff, request: HttpServletRequest): Map<String, Any?> {
        val scope = Operators.oneOf(body.scope, SCOPES, "SCOPE_INVALID")
        val version = body.expectedVersion ?: throw com.pass.admin.application.AdminRefusal.invalid("VERSION_REQUIRED")
        val command = command(request, AdminAction.KILL_SWITCH_OFF, body.reason, scope,
            mapOf("scope" to scope, "expectedVersion" to version.toString()), body.otp)
        return Operators.answer(commands.run(command) { targets.killSwitchRelease(scope, body.reason.trim(), version) })
    }

    @GetMapping("/admin/v1/limits")
    fun limits(): Any = targets.limits()

    @PutMapping("/admin/v1/limits")
    fun changeLimit(@RequestBody body: LimitUpdate, request: HttpServletRequest): Map<String, Any?> {
        val value = body.value?.trim()?.takeIf { it.isNotEmpty() }
        val fields = buildMap { put("scope", body.scope); put("limitKey", body.limitKey); put("value", value ?: "null") }
        val command = command(request, AdminAction.RISK_LIMIT_UPDATE, body.reason, "${body.scope}/${body.limitKey}".take(128), fields, body.otp)
        return Operators.answer(commands.run(command) { targets.changeLimit(body.scope, body.limitKey, value, body.reason.trim()) })
    }

    private fun command(request: HttpServletRequest, action: AdminAction, reason: String, targetId: String, fields: Map<String, String>,
                        otp: String?): AdminCommand {
        val operator = Operators.of(request)
        return AdminCommand(action, operator.id, operator.ipMasked, reason, targetId, null, fields.mapValues { it.value.take(MAX_FIELD) }, otp)
    }

    private companion object {
        val SCOPES = setOf("GLOBAL", "STRATEGIES")
        const val MAX_FIELD = 100
    }
}
