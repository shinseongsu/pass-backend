package com.pass.broker.kis.presentation

import com.pass.broker.kis.application.AccountListService
import com.pass.broker.kis.application.BalanceQueryService
import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.QuoteQueryService
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerAccountsResponse
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.support.internalapi.InternalProblems
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Internal broker API (06-증권사-연결.md 6-4, 6-5, 6-6, 6-8). Same paths and formats in every broker server. */
@RestController
@RequestMapping("/internal/v1/broker")
class BrokerQueryController(
    private val accounts: AccountListService,
    private val balances: BalanceQueryService,
    private val quotes: QuoteQueryService,
) {
    @GetMapping("/accounts")
    fun accounts(): BrokerAccountsResponse = accounts.list()

    @GetMapping("/accounts/{accountId}/balance")
    fun balance(@PathVariable accountId: String, @RequestParam(required = false) environment: String?): BalanceSnapshot =
        balances.balance(accountId, environment)

    @GetMapping("/quotes/{market}/{symbol}")
    fun quote(@PathVariable market: String, @PathVariable symbol: String, @RequestParam(required = false) exchange: String?): BrokerQuote =
        quotes.quote(market, symbol, exchange)

    @GetMapping("/health")
    fun health(): Map<String, Any> = accounts.health()

    @ExceptionHandler(BrokerFailure::class)
    fun failure(failure: BrokerFailure): ResponseEntity<InternalProblem> =
        InternalProblems.response(failure.code.status, failure.code.name, failure.detail, failure.brokerCode)

    // Unexpected errors never echo exception text.
    @ExceptionHandler(Exception::class)
    fun unexpected(@Suppress("UNUSED_PARAMETER") exception: Exception): ResponseEntity<InternalProblem> =
        InternalProblems.response(500, BrokerErrorCode.INTERNAL_ERROR.name)
}
