package com.pass.admin.presentation

import com.pass.admin.application.AdminCommand
import com.pass.admin.application.AdminCommandService
import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.port.AdminTargets
import com.pass.admin.domain.AdminAction
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

data class CorporateActionConfirm(val reason: String = "", val payDate: String? = null, val otp: String? = null)

/**
 * 권리 (07 D7, 16단계): every collected dividend and split, 확인 (OTP: it lets money and shares move in users' accounts),
 * 보류, and "지금 수집하고 반영". Two audit lines per action like every other operator action (02 6.3).
 */
@RestController
class CorporateActionAdminController(private val commands: AdminCommandService, private val targets: AdminTargets) {
    @GetMapping("/admin/v1/corporate-actions")
    fun list(): Any = targets.corporateActions()

    @PostMapping("/admin/v1/corporate-actions/{actionId}/confirm")
    fun confirm(@PathVariable actionId: String, @RequestBody body: CorporateActionConfirm, request: HttpServletRequest): Map<String, Any?> {
        val id = Operators.id(actionId)
        val payDate = body.payDate?.takeIf { it.isNotBlank() }?.also { if (!DATE.matches(it)) throw AdminRefusal.invalid("PAY_DATE_INVALID") }
        val fields = buildMap { put("actionId", id); payDate?.let { put("payDate", it) } }
        val command = command(request, AdminAction.CORPORATE_ACTION_CONFIRM, body.reason, id, fields, body.otp)
        return Operators.answer(commands.run(command) { targets.confirmCorporateAction(id, payDate) })
    }

    @PostMapping("/admin/v1/corporate-actions/{actionId}/hold")
    fun hold(@PathVariable actionId: String, @RequestBody body: ReasonOnly, request: HttpServletRequest): Map<String, Any?> {
        val id = Operators.id(actionId)
        val command = command(request, AdminAction.CORPORATE_ACTION_HOLD, body.reason, id, mapOf("actionId" to id), null)
        return Operators.answer(commands.run(command) { targets.holdCorporateAction(id, body.reason.trim()) })
    }

    @PostMapping("/admin/v1/corporate-actions/run")
    fun run(@RequestBody body: ReasonOnly, request: HttpServletRequest): Map<String, Any?> {
        val command = command(request, AdminAction.CORPORATE_ACTION_RUN, body.reason, null, emptyMap(), null)
        return Operators.answer(commands.run(command) { targets.runCorporateActions() })
    }

    private fun command(request: HttpServletRequest, action: AdminAction, reason: String, targetId: String?, fields: Map<String, String>,
                        otp: String?): AdminCommand {
        val operator = Operators.of(request)
        return AdminCommand(action, operator.id, operator.ipMasked, reason, targetId, null, fields, otp)
    }

    private companion object {
        val DATE = Regex("\\d{4}-\\d{2}-\\d{2}")
    }
}
