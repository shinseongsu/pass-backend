package com.pass.strategy.presentation

import com.pass.strategy.application.BacktestList
import com.pass.strategy.application.BacktestService
import com.pass.strategy.application.BacktestView
import com.pass.strategy.application.NewBacktest
import com.pass.support.internalapi.InternalAuthFilter
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** 백테스트 (07 A15-7), through the gateway only; the user is the signed `X-Pass-User-Id`. Somebody else's run is 404. */
@RestController
@RequestMapping("/api/v1/strategies/backtests")
class BacktestController(private val service: BacktestService) {
    /** 202: the run is queued; the screen reads `GET .../{id}` until DONE or FAILED. */
    @PostMapping
    fun start(@RequestBody body: NewBacktest, request: HttpServletRequest): ResponseEntity<BacktestView> =
        ResponseEntity.status(202).body(service.start(user(request), body))

    @GetMapping
    fun list(@RequestParam(required = false) strategyId: String?, request: HttpServletRequest): BacktestList =
        service.list(user(request), strategyId)

    @GetMapping("/{id}")
    fun get(@PathVariable id: String, request: HttpServletRequest): BacktestView = service.get(user(request), id)

    private fun user(request: HttpServletRequest) = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
}
