package com.pass.broker.upbit.presentation

import com.pass.broker.upbit.application.UpbitQuoteFailure
import com.pass.broker.upbit.application.UpbitQuoteService
import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerOrderBook
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.contracts.internal.broker.CryptoMarketList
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
class UpbitBrokerController(private val quotes: UpbitQuoteService, private val bars: com.pass.broker.upbit.application.UpbitBarService) {
    @GetMapping("/quotes/{market}/{symbol}")
    fun quote(@PathVariable market: String, @PathVariable symbol: String): BrokerQuote = quotes.quote(market, symbol)

    @GetMapping("/orderbooks/{market}/{symbol}")
    fun orderBook(@PathVariable market: String, @PathVariable symbol: String): BrokerOrderBook = quotes.orderBook(market, symbol)

    /** 19-d: Upbit's KRW pairs with 유의·주의, instrument-server only (application.yaml). */
    @GetMapping("/markets/{market}")
    fun markets(@PathVariable market: String): CryptoMarketList = quotes.markets(market)

    /** 06 6-6 봉 (18단계 백테스트): day or one-minute candles, market-server only. */
    @GetMapping("/bars/{market}/{symbol}")
    fun bars(@PathVariable market: String, @PathVariable symbol: String, @org.springframework.web.bind.annotation.RequestParam interval: String,
             @org.springframework.web.bind.annotation.RequestParam from: String, @org.springframework.web.bind.annotation.RequestParam to: String) =
        bars.bars(market, symbol, interval, from, to)

    @GetMapping("/health")
    fun health(): Map<String, Any> = mapOf("broker" to "UPBIT", "readOnly" to true, "publicOnly" to true)

    @ExceptionHandler(UpbitQuoteFailure::class)
    fun failure(failure: UpbitQuoteFailure): ResponseEntity<InternalProblem> = InternalProblems.response(failure.code.status, failure.code.name)

    @ExceptionHandler(Exception::class)
    fun unexpected(@Suppress("UNUSED_PARAMETER") exception: Exception): ResponseEntity<InternalProblem> =
        InternalProblems.response(500, BrokerErrorCode.INTERNAL_ERROR.name)
}
