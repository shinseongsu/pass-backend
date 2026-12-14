package com.pass.admin.presentation

import com.pass.admin.application.AdminCommand
import com.pass.admin.application.AdminCommandService
import com.pass.admin.application.port.AdminTargets
import com.pass.admin.domain.AdminAction
import jakarta.servlet.http.HttpServletRequest
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * 전략 (07 A6 관리자, 11단계): every user's strategies and their recent runs, and turning one off with a reason (two audit
 * lines like every action). Stopping all strategies at once is the kill switch's `STRATEGIES` scope (05 6-9), not here.
 */
@RestController
class StrategyAdminController(private val commands: AdminCommandService, private val targets: AdminTargets) {
    @GetMapping("/admin/v1/strategies")
    fun strategies(): Any = targets.strategies()

    @GetMapping("/admin/v1/strategies/runs")
    fun runs(): Any = targets.strategyRuns()

    @PostMapping("/admin/v1/strategies/{strategyId}/disable")
    fun disable(@PathVariable strategyId: String, @RequestBody body: ReasonOnly, request: HttpServletRequest): Map<String, Any?> {
        val id = Operators.id(strategyId)
        val operator = Operators.of(request)
        val command = AdminCommand(AdminAction.STRATEGY_DISABLE, operator.id, operator.ipMasked, body.reason, id, null,
            mapOf("strategyId" to id), null)
        return Operators.answer(commands.run(command) { targets.disableStrategy(id) })
    }
}
