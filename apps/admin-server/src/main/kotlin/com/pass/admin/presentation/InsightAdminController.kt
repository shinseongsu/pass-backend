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

/**
 * 공시 (07 C6, 17단계): DART·EDGAR sources (key or User-Agent set or not — never the value), "지금 수집", "다시 색인".
 * Two audit lines per action like every other operator action (02 6.3).
 */
@RestController
class InsightAdminController(private val commands: AdminCommandService, private val targets: AdminTargets) {
    @GetMapping("/admin/v1/insight/sources")
    fun sources(): Any = targets.insightSources()

    @PostMapping("/admin/v1/insight/sources/{code}/run")
    fun run(@PathVariable code: String, @RequestBody body: ReasonOnly, request: HttpServletRequest): Map<String, Any?> {
        val source = code.trim().uppercase().takeIf { it in SOURCES } ?: throw AdminRefusal.invalid("SOURCE_UNKNOWN")
        val command = command(request, AdminAction.INSIGHT_RUN, body.reason, source)
        return Operators.answer(commands.run(command) { targets.runInsightSource(source) })
    }

    @PostMapping("/admin/v1/insight/reindex")
    fun reindex(@RequestBody body: ReasonOnly, request: HttpServletRequest): Map<String, Any?> =
        Operators.answer(commands.run(command(request, AdminAction.INSIGHT_REINDEX, body.reason, null)) { targets.reindexInsight() })

    private fun command(request: HttpServletRequest, action: AdminAction, reason: String, source: String?): AdminCommand {
        val operator = Operators.of(request)
        return AdminCommand(action, operator.id, operator.ipMasked, reason, source, null, source?.let { mapOf("source" to it) }.orEmpty(), null)
    }

    private companion object {
        val SOURCES = setOf("DART", "EDGAR")
    }
}
