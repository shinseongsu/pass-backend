package com.pass.market.presentation

import com.pass.market.application.QuoteUnavailable
import com.pass.support.logging.ErrorBodies
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

/** Screen error body (02 6장): `code`, `message`, `traceId`, and `requestId` with the same value while screens move over. */
@RestControllerAdvice
class MarketErrors {
    @ExceptionHandler(QuoteUnavailable::class)
    fun unavailable(failure: QuoteUnavailable): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(failure.status).body(ErrorBodies.of(failure.code, failure.message.orEmpty()))
}
