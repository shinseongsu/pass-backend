package com.pass.trade.presentation

import com.pass.contracts.internal.trade.StrategyOrderRequest
import com.pass.contracts.internal.trade.StrategySources
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import com.pass.trade.application.NewOrderRequest
import com.pass.trade.application.OrderView
import com.pass.trade.application.PlaceOrderService
import com.pass.trade.application.TradeFailure
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * `POST /internal/v1/orders` (05 6-6, 07 A6): strategy-server's order entry (allowed callers: strategy-server only). The
 * user is the signed `X-Pass-User-Id` = the strategy's owner; `source` must be `strategy:<strategy ID>`. Everything else is
 * the screen's path: same checks, same idempotency by `clientOrderId`, same answer (201 new, 200 replayed).
 */
@RestController
class InternalOrderController(private val place: PlaceOrderService) {
    @PostMapping("/internal/v1/orders")
    fun place(@RequestBody body: StrategyOrderRequest, request: HttpServletRequest): ResponseEntity<OrderView> {
        if (!StrategySources.PATTERN.matches(body.source)) throw TradeFailure(400, "INVALID_SOURCE", "전략 주문의 출처가 올바르지 않습니다.")
        val order = NewOrderRequest(body.clientOrderId, body.accountId, body.environment, body.symbol, body.exchangeCode, body.side,
            body.orderType, body.quantity, body.price, body.currency, body.amount)
        val view = place.place(request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?, order, body.source)
        return ResponseEntity.status(if (view.replayed) 200 else 201).body(view)
    }

    @ExceptionHandler(TradeFailure::class)
    fun failed(failure: TradeFailure): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(failure.status).body(ErrorBodies.of(failure.code, failure.detail))

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(400).body(ErrorBodies.of("INVALID_ORDER", "주문 내용을 읽을 수 없습니다."))
}
