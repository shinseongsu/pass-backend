package com.pass.broker.virtual.presentation

import com.pass.broker.virtual.application.CorporateActionQueries
import com.pass.broker.virtual.application.CorporateActionService
import com.pass.broker.virtual.application.VirtualRequestRefused
import com.pass.broker.virtual.domain.CorporateActionEntry
import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.broker.AccountCorporateActionView
import com.pass.contracts.internal.broker.AccountCorporateActionsResponse
import com.pass.contracts.internal.broker.CorporateActionApplyRequest
import com.pass.contracts.internal.broker.CorporateActionApplyResult
import com.pass.contracts.internal.broker.HeldSymbolsResponse
import com.pass.core.Market
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.internalapi.InternalProblems
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 권리 (아키텍처 F-11, 09 6.2). `apply` and `held-symbols` ← corporate-action-server only; an account's own list ←
 * account-server for the signed owner (404 for anyone else, like every account path).
 */
@RestController
@RequestMapping("/internal/v1/broker")
class CorporateActionController(private val service: CorporateActionService, private val queries: CorporateActionQueries) {
    @PostMapping("/corporate-actions/apply")
    fun apply(@RequestBody body: CorporateActionApplyRequest): CorporateActionApplyResult = service.apply(body)

    @GetMapping("/corporate-actions/held-symbols")
    fun held(@RequestParam market: Market): HeldSymbolsResponse = HeldSymbolsResponse(market, queries.heldSymbols(market))

    @GetMapping("/accounts/{accountId}/corporate-actions")
    fun ofAccount(@PathVariable accountId: String, request: HttpServletRequest): AccountCorporateActionsResponse =
        AccountCorporateActionsResponse(queries.ofAccount(request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?, accountId).map(::view))

    @ExceptionHandler(VirtualRequestRefused::class)
    fun refused(failure: VirtualRequestRefused): ResponseEntity<InternalProblem> = InternalProblems.response(failure.status, failure.code)

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<InternalProblem> = InternalProblems.response(400, "INVALID_REQUEST")

    private fun view(e: CorporateActionEntry) = AccountCorporateActionView(e.key.actionId, e.actionType, e.status.name, e.symbol, e.exchange,
        e.currency, e.quantityBefore.plain(), e.quantityAfter?.plain(), e.cashPerShare?.plain(), e.grossAmount?.plain(),
        e.taxAmount?.plain(), e.netAmount?.plain(), e.fractionCash?.plain(), e.averagePriceAfter?.plain(), e.payDate, e.createdAt, e.paidAt)

    // "3610", never "3.61E+3": trailing zeros go, the exponent never appears.
    private fun java.math.BigDecimal.plain() = stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }
}
