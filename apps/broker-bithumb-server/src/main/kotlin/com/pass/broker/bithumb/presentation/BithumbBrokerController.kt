package com.pass.broker.bithumb.presentation

import com.pass.broker.bithumb.application.BithumbQuoteFailure
import com.pass.broker.bithumb.application.BithumbQuoteService
import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerOrderBook
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.support.internalapi.InternalProblems
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Same paths and shapes as the other broker servers (06 6-6), market-server only. Public quotes: no other path exists. */
@RestController
@RequestMapping("/internal/v1/broker")
class BithumbBrokerController(private val quotes: BithumbQuoteService) {
    @GetMapping("/quotes/{market}/{symbol}")
    fun quote(@PathVariable market: String, @PathVariable symbol: String): BrokerQuote = quotes.quote(market, symbol)

    @GetMapping("/orderbooks/{market}/{symbol}")
    fun orderBook(@PathVariable market: String, @PathVariable symbol: String): BrokerOrderBook = quotes.orderBook(market, symbol)

    @GetMapping("/health")
    fun health(): Map<String, Any> = mapOf("broker" to "BITHUMB", "readOnly" to true, "publicOnly" to true)

    @ExceptionHandler(BithumbQuoteFailure::class)
    fun failure(failure: BithumbQuoteFailure): ResponseEntity<InternalProblem> = InternalProblems.response(failure.code.status, failure.code.name)

    @ExceptionHandler(Exception::class)
    fun unexpected(@Suppress("UNUSED_PARAMETER") exception: Exception): ResponseEntity<InternalProblem> =
        InternalProblems.response(500, BrokerErrorCode.INTERNAL_ERROR.name)
}
