package com.pass.strategy.presentation

import com.pass.strategy.application.NewStrategy
import com.pass.strategy.application.RunList
import com.pass.strategy.application.StrategyFailure
import com.pass.strategy.application.StrategyList
import com.pass.strategy.application.StrategyService
import com.pass.strategy.application.StrategyView
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.bind.annotation.RestControllerAdvice

/**
 * The user's strategies (07 A6), through the gateway only. The user is the signed `X-Pass-User-Id`, never a parameter.
 * Turning on takes `X-Step-Up-Token` (the password typed again, 사용자 결정 2026-12-13); turning off does not.
 */
@RestController
@RequestMapping("/api/v1/strategies")
class StrategyController(private val service: StrategyService) {
    @GetMapping
    fun list(request: HttpServletRequest): StrategyList = service.list(user(request))

    @PostMapping
    fun create(@RequestBody body: NewStrategy, request: HttpServletRequest): ResponseEntity<StrategyView> =
        ResponseEntity.status(201).body(service.create(user(request), body))

    @PostMapping("/{id}/enable")
    fun enable(@PathVariable id: String, @RequestHeader("X-Step-Up-Token", required = false) stepUp: String?,
               request: HttpServletRequest): StrategyView = service.enable(user(request), id, stepUp)

    @PostMapping("/{id}/disable")
    fun disable(@PathVariable id: String, request: HttpServletRequest): StrategyView = service.disable(user(request), id)

    @DeleteMapping("/{id}")
    fun delete(@PathVariable id: String, request: HttpServletRequest): ResponseEntity<Void> {
        service.delete(user(request), id)
        return ResponseEntity.noContent().build()
    }

    @GetMapping("/runs")
    fun runs(@RequestParam(required = false) strategyId: String?, @RequestParam(defaultValue = "50") limit: Int,
             request: HttpServletRequest): RunList = service.runs(user(request), strategyId, limit)

    private fun user(request: HttpServletRequest) = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
}

/** Operators (07 A6 관리자), admin-server only; the audit lines are admin-server's. */
@RestController
@RequestMapping("/internal/v1/admin/strategies")
class AdminStrategyController(private val service: StrategyService) {
    @GetMapping
    fun list(@RequestParam(defaultValue = "100") limit: Int): StrategyList = service.adminList(limit)

    @GetMapping("/runs")
    fun runs(@RequestParam(defaultValue = "100") limit: Int): RunList = service.adminRuns(limit)

    @PostMapping("/{id}/disable")
    fun disable(@PathVariable id: String): StrategyView = service.adminDisable(id)
}

/** Error body (02 6장): `code`, `message`, `traceId`. 428 also names the step-up purpose for the screen. */
@RestControllerAdvice
class StrategyErrors {
    @ExceptionHandler(StrategyFailure::class)
    fun failed(failure: StrategyFailure): ResponseEntity<Map<String, Any?>> {
        val body = ErrorBodies.of(failure.code, failure.message)
        return ResponseEntity.status(failure.status).body(if (failure.status == 428) body + ("purpose" to "STRATEGY_ENABLE") else body)
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(400).body(ErrorBodies.of("INVALID_STRATEGY", "전략 내용을 읽을 수 없어요."))
}
