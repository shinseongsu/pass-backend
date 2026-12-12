package com.pass.risk.presentation

import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.risk.RiskCheckRequest
import com.pass.contracts.internal.risk.RiskCheckResult
import com.pass.core.Market
import com.pass.risk.application.KillSwitchService
import com.pass.risk.application.KillSwitchView
import com.pass.risk.application.LimitService
import com.pass.risk.application.RiskCheckService
import com.pass.risk.application.RiskRequestRefused
import com.pass.risk.application.RiskSettings
import com.pass.risk.application.UsageService
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.internalapi.InternalProblems
import com.pass.support.logging.ErrorBodies
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class KillSwitchChange(val scope: String = "GLOBAL", val reason: String = "", val expectedVersion: Long? = null)

/**
 * risk API (05 6-7, 6-9). Internal: checks ← trade only, kill switch changes ← admin only (application.yaml). Screens
 * (through the gateway) only read: the switch state and the user's own limits and today's use. Users cannot turn the
 * switch on: in a service with many users one user's switch would stop everyone (12단계 관리자 화면에서).
 */
@RestController
class RiskControllers(
    private val checks: RiskCheckService,
    private val switches: KillSwitchService,
    private val limits: LimitService,
    private val usage: UsageService,
    private val settings: RiskSettings,
) {
    @PostMapping("/internal/v1/risk/checks")
    fun check(@RequestBody body: RiskCheckRequest, request: HttpServletRequest): RiskCheckResult = checks.check(user(request), body)

    @GetMapping("/internal/v1/admin/risk/kill-switch")
    fun adminStatus(): List<KillSwitchView> = switches.status()

    @PostMapping("/internal/v1/admin/risk/kill-switch/on")
    fun turnOn(@RequestBody body: KillSwitchChange): KillSwitchView = switches.turnOn(body.scope, "MANUAL", body.reason)

    @PostMapping("/internal/v1/admin/risk/kill-switch/release")
    fun release(@RequestBody body: KillSwitchChange): KillSwitchView =
        switches.release(body.scope, body.reason, body.expectedVersion ?: throw RiskRequestRefused(400, "VERSION_REQUIRED"))

    @GetMapping("/api/v1/risk/kill-switch")
    fun status(): Map<String, Any> = mapOf("switches" to switches.status())

    /** The limits that apply to the signed-in user, today's use of one of their accounts, and whether the numbers are 임시값. */
    @GetMapping("/api/v1/risk/limits")
    fun myLimits(@RequestParam market: Market, @RequestParam(required = false) accountId: String?, request: HttpServletRequest): Map<String, Any?> {
        val user = user(request) ?: throw RiskRequestRefused(401, "LOGIN_REQUIRED")
        val limit = limits.effective(user, market)
        return linkedMapOf("market" to market.name, "provisional" to settings.provisional, "limits" to LimitViews.of(limit),
            "today" to accountId?.let { usage.today(user, it, market) })
    }

    @ExceptionHandler(RiskRequestRefused::class)
    fun refused(failure: RiskRequestRefused, request: HttpServletRequest): ResponseEntity<*> =
        if (request.requestURI.startsWith("/api/")) ResponseEntity.status(failure.status).body(ErrorBodies.of(failure.code, MESSAGE))
        else InternalProblems.response(failure.status, failure.code)

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<InternalProblem> = InternalProblems.response(400, "INVALID_REQUEST")

    private fun user(request: HttpServletRequest) = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?

    private companion object {
        const val MESSAGE = "요청을 처리할 수 없습니다."
    }
}
