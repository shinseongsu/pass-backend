package com.pass.broker.kis.presentation

import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.RealtimeSubscriptionService
import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.broker.BrokerSubscriptionLimits
import com.pass.contracts.internal.broker.BrokerSubscriptionRequest
import com.pass.contracts.internal.broker.BrokerSubscriptionsResponse
import com.pass.support.internalapi.InternalProblems
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

/** Realtime subscriptions as one wanted list (06-증권사-연결.md 6-7). Callers: market-server only (allow list). */
@RestController
@RequestMapping("/internal/v1/broker/subscriptions")
class SubscriptionController(private val subscriptions: RealtimeSubscriptionService) {
    @PutMapping
    fun replace(@RequestBody request: BrokerSubscriptionRequest): BrokerSubscriptionsResponse {
        if (request.items.size > BrokerSubscriptionLimits.MAX_ITEMS) throw BrokerFailure(com.pass.contracts.internal.broker.BrokerErrorCode.INVALID_SYMBOL, "구독 목록이 너무 깁니다.")
        return subscriptions.replace(request)
    }

    @GetMapping
    fun status(): BrokerSubscriptionsResponse = subscriptions.status()

    @ExceptionHandler(BrokerFailure::class)
    fun failure(failure: BrokerFailure): ResponseEntity<InternalProblem> =
        InternalProblems.response(failure.code.status, failure.code.name, failure.detail, failure.brokerCode)
}
