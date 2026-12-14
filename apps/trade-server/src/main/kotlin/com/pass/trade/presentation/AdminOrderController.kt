package com.pass.trade.presentation

import com.pass.contracts.internal.InternalProblem
import com.pass.core.OrderStatus
import com.pass.support.internalapi.InternalProblems
import com.pass.trade.application.AdminOrderQueries
import com.pass.trade.application.RecoveryService
import com.pass.trade.application.TradeFailure
import com.pass.trade.application.port.OrderSearch
import java.time.Instant
import java.time.format.DateTimeParseException
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

data class RecheckView(val orderId: String, val status: String, val resolved: Boolean)

/**
 * trade admin API (05 6-6, 12단계; 02 6.3.1), admin-server only (allow list `/internal/v1/admin/...`): the orders whose result
 * is unknown, "ask broker-virtual now" for one of them, and the operators' order search and detail. Nothing here sends an
 * order again or writes a state by hand.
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

    @GetMapping("/internal/v1/admin/orders")
    fun search(
        @RequestParam(required = false) userId: String?, @RequestParam(required = false) accountId: String?,
        @RequestParam(required = false) symbol: String?, @RequestParam(required = false) status: String?,
        @RequestParam(required = false) from: String?, @RequestParam(required = false) to: String?,
        @RequestParam(required = false) cursor: String?, @RequestParam(defaultValue = "50") limit: Int,
    ): ResponseEntity<*> {
        val state = status?.takeIf { it.isNotBlank() }?.let { value ->
            OrderStatus.entries.firstOrNull { it.name == value } ?: throw TradeFailure(400, "STATUS_INVALID", "")
        }
        val criteria = OrderSearch(id(userId), id(accountId), symbol?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
            ?.also { if (!SYMBOL.matches(it)) throw TradeFailure(400, "SYMBOL_INVALID", "") }, state, instant(from), instant(to), id(cursor), limit)
        return fresh(queries.search(criteria))
    }

    @GetMapping("/internal/v1/admin/orders/{orderId}")
    fun detail(@PathVariable orderId: String, @RequestParam(required = false) userId: String?): ResponseEntity<*> {
        val detail = queries.detail(id(orderId) ?: throw TradeFailure(400, "ID_INVALID", ""), id(userId))
            ?: return InternalProblems.response(404, "ORDER_NOT_FOUND")
        return fresh(detail)
    }

    @ExceptionHandler(TradeFailure::class)
    fun refused(failure: TradeFailure): ResponseEntity<InternalProblem> = InternalProblems.response(failure.status, failure.code)

    private fun <T : Any> fresh(body: T): ResponseEntity<T> = ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body)

    private fun id(value: String?): String? = value?.takeIf { it.isNotBlank() }
        ?.also { if (!UUID.matches(it)) throw TradeFailure(400, "ID_INVALID", "") }

    private fun instant(value: String?): Instant? = value?.takeIf { it.isNotBlank() }?.let {
        try { Instant.parse(it) } catch (_: DateTimeParseException) { throw TradeFailure(400, "DATE_INVALID", "") }
    }

    private companion object {
        val UUID = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
        val SYMBOL = Regex("^[A-Z0-9.-]{1,32}$")
    }
}
