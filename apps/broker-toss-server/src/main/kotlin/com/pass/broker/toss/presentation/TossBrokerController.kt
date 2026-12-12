package com.pass.broker.toss.presentation

import com.pass.broker.toss.application.TossQuoteFailure
import com.pass.broker.toss.application.TossQuoteService
import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.support.internalapi.InternalProblems
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** Same path and shape as broker-kis (06 6-6), so market reads both with one contract. Read-only: no other path. */
@RestController
@RequestMapping("/internal/v1/broker")
class TossBrokerController(private val quotes: TossQuoteService) {
    @GetMapping("/quotes/{market}/{symbol}")
    fun quote(@PathVariable market: String, @PathVariable symbol: String, @RequestParam(required = false) exchange: String?): BrokerQuote =
        quotes.quote(market, symbol, exchange)

    @GetMapping("/health")
    fun health(): Map<String, Any> = mapOf("broker" to "TOSS", "readOnly" to true)

    @ExceptionHandler(TossQuoteFailure::class)
    fun failure(failure: TossQuoteFailure): ResponseEntity<InternalProblem> = InternalProblems.response(failure.code.status, failure.code.name)

    @ExceptionHandler(Exception::class)
    fun unexpected(@Suppress("UNUSED_PARAMETER") exception: Exception): ResponseEntity<InternalProblem> =
        InternalProblems.response(500, BrokerErrorCode.INTERNAL_ERROR.name)
}
