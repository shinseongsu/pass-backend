package com.pass.trade.presentation

import com.pass.core.OrderStatus
import com.pass.support.internalapi.InternalProblems
import com.pass.trade.application.AdminOrderQueries
import com.pass.trade.application.RecoveryService
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class RecheckView(val orderId: String, val status: String, val resolved: Boolean)

/**
 * trade admin API (05 6-6, 12단계), admin-server only (allow list `/internal/v1/admin/...`): the orders whose result is
 * unknown, and "ask broker-virtual now" for one of them. Nothing here sends an order again or writes a state by hand.
 */
@RestController
class AdminOrderController(private val queries: AdminOrderQueries, private val recovery: RecoveryService) {
    @GetMapping("/internal/v1/admin/orders/unknown")
    fun unknown(@RequestParam(defaultValue = "200") limit: Int): Map<String, Any> {
        val rows = queries.unknown(limit)
        return mapOf("orders" to rows, "count" to rows.size)
    }

    @PostMapping("/internal/v1/admin/orders/{orderId}/recheck")
    fun recheck(@PathVariable orderId: String): ResponseEntity<*> {
        val order = recovery.recheck(orderId) ?: return InternalProblems.response(404, "ORDER_NOT_FOUND")
        return ResponseEntity.ok(RecheckView(order.id, order.status.name, order.status != OrderStatus.UNKNOWN))
    }
}
