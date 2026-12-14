package com.pass.admin.presentation

import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.CustomerReadService
import com.pass.admin.application.ReadAnswer
import com.pass.admin.application.ReadRequest
import com.pass.admin.application.port.CustomerLookups
import com.pass.admin.domain.ReadKind
import com.pass.admin.presentation.ReadRequests.fresh
import jakarta.servlet.http.HttpServletRequest
import java.time.Clock
import java.time.temporal.ChronoUnit
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * 주문 조회 (02 6.3.1): every order by member, account, symbol, state and Seoul dates, newest first, and one order with its
 * events and fills. Without a member or an account the period is at most 31 days (default the last 7). One `READ` line each.
 */
@RestController
class OrderReadController(private val reads: CustomerReadService, private val lookups: CustomerLookups, private val clock: Clock) {
    @GetMapping("/admin/v1/orders")
    fun search(
        @RequestParam(defaultValue = "") reason: String, @RequestParam(required = false) userId: String?,
        @RequestParam(required = false) accountId: String?, @RequestParam(required = false) symbol: String?,
        @RequestParam(required = false) status: String?, @RequestParam(required = false) from: String?,
        @RequestParam(required = false) to: String?, @RequestParam(required = false) cursor: String?,
        @RequestParam(required = false) limit: Int?, request: HttpServletRequest,
    ): Any {
        val (member, account) = ReadRequests.optionalId(userId) to ReadRequests.optionalId(accountId)
        val code = ReadRequests.symbol(symbol)
        val state = ReadRequests.oneOfOrNull(status, ReadRequests.ORDER_STATUSES, "STATUS_INVALID")
        var (fromDay, toDay) = ReadRequests.date(from) to ReadRequests.date(to)
        if (member == null && account == null) {
            toDay = toDay ?: ReadRequests.today(clock)
            fromDay = fromDay ?: toDay.minusDays(DEFAULT_DAYS - 1)
            if (fromDay > toDay || ChronoUnit.DAYS.between(fromDay, toDay) + 1 > MAX_DAYS) throw AdminRefusal.invalid("PERIOD_TOO_LONG")
        }
        val next = ReadRequests.optionalId(cursor)
        val size = (limit ?: DEFAULT_ORDERS).coerceIn(1, MAX_ORDERS)
        val conditions = buildMap {
            member?.let { put("userId", it) }; account?.let { put("accountId", it) }; code?.let { put("symbol", it) }
            state?.let { put("status", it) }; fromDay?.let { put("from", it.toString()) }; toDay?.let { put("to", it.toString()) }
            next?.let { put("cursor", it) }; put("limit", size.toString())
        }
        val query = mapOf("userId" to member, "accountId" to account, "symbol" to code, "status" to state,
            "from" to fromDay?.let(ReadRequests::start)?.toString(), "to" to toDay?.let(ReadRequests::end)?.toString(),
            "cursor" to next, "limit" to size.toString())
        return fresh(reads.read(read(request, ReadKind.ORDER_SEARCH, reason, member ?: account, conditions)) {
            val answer = lookups.orders(query)
            val rows = ReadRequests.rows(answer, "orders")
            ReadAnswer(answer, rows.mapNotNull { it["userId"] as? String }, rows.size, answer["nextCursor"] != null)
        })
    }

    /** One order; with [userId] (the member screen always sends it) trade answers only if that member owns it. */
    @GetMapping("/admin/v1/orders/{orderId}")
    fun order(
        @PathVariable orderId: String, @RequestParam(defaultValue = "") reason: String, @RequestParam(required = false) userId: String?,
        request: HttpServletRequest,
    ): Any {
        val id = Operators.id(orderId)
        val member = ReadRequests.optionalId(userId)
        val conditions = member?.let { mapOf("userId" to it) }.orEmpty()
        return fresh(reads.read(read(request, ReadKind.ORDER_VIEW, reason, id, conditions)) {
            val answer = lookups.order(id, member)
            @Suppress("UNCHECKED_CAST")
            val owner = (answer["row"] as? Map<String, Any?>)?.get("userId") as? String
            ReadAnswer(answer, listOfNotNull(owner), 1)
        })
    }

    private fun read(request: HttpServletRequest, kind: ReadKind, reason: String, target: String?, conditions: Map<String, String>): ReadRequest {
        val operator = Operators.of(request)
        return ReadRequest(kind, operator.id, operator.ipMasked, reason, target, conditions)
    }

    private companion object {
        const val DEFAULT_DAYS = 7L
        const val MAX_DAYS = 31L
        const val DEFAULT_ORDERS = 50
        const val MAX_ORDERS = 100
    }
}
