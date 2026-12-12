package com.pass.trade.presentation

import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import com.pass.trade.application.CancelOrderService
import com.pass.trade.application.NewOrderRequest
import com.pass.trade.application.OrderView
import com.pass.trade.application.PlaceOrderService
import com.pass.trade.application.TradeFailure
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController

/**
 * Orders from the screen (05 6-1), through the gateway only (signed, user in `X-Pass-User-Id`). A new order is 201, the
 * same `clientOrderId` again 200 + `replayed`. Refusals by risk or broker-virtual are orders too (201, `status=REJECTED`).
 * The source of a screen order is always `manual`; strategies will use an internal path.
 */
@RestController
class OrderController(private val place: PlaceOrderService, private val cancels: CancelOrderService) {
    @PostMapping("/api/v1/orders")
    fun place(@RequestBody body: NewOrderRequest, request: HttpServletRequest): ResponseEntity<OrderView> {
        val view = place.place(user(request), body)
        return ResponseEntity.status(if (view.replayed) 200 else 201).body(view)
    }

    @GetMapping("/api/v1/orders/{orderId}")
    fun one(@PathVariable orderId: String, request: HttpServletRequest): OrderView = cancels.find(user(request), orderId)

    @PostMapping("/api/v1/orders/{orderId}/cancel")
    fun cancel(@PathVariable orderId: String, request: HttpServletRequest): OrderView = cancels.cancel(user(request), orderId)

    @ExceptionHandler(TradeFailure::class)
    fun failed(failure: TradeFailure): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(failure.status).body(ErrorBodies.of(failure.code, failure.detail))

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(400).body(ErrorBodies.of("INVALID_ORDER", "주문 내용을 읽을 수 없습니다."))

    private fun user(request: HttpServletRequest) = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
}
