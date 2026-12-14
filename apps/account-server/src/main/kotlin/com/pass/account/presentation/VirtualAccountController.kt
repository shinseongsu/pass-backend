package com.pass.account.presentation

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.VirtualAccountService
import com.pass.account.application.daily.DailyQueryService
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import com.pass.support.logging.TraceIds
import jakarta.servlet.http.HttpServletRequest
import java.time.LocalDate
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Virtual account screens (03 6.1 paths, 03 0장). Only the signed-in user's accounts: the user comes from the signed
 * gateway call and broker-virtual answers 404 for any other account (09 6.3).
 */
@RestController
class VirtualAccountController(private val service: VirtualAccountService, private val daily: DailyQueryService) {
    @GetMapping("/api/v1/accounts")
    fun accounts(request: HttpServletRequest): ResponseEntity<Any> = answer { service.overview(user(request)) }

    @GetMapping("/api/v1/accounts/balance")
    fun balance(@RequestParam accountId: String, request: HttpServletRequest): ResponseEntity<Any> =
        answer { AccountResponse.from(service.balance(user(request), accountId)) }

    @GetMapping("/api/v1/accounts/orders")
    fun orders(@RequestParam accountId: String, request: HttpServletRequest): ResponseEntity<Any> =
        answer { mapOf("orders" to service.orders(user(request), accountId)) }

    /** 배당·분할 (09 4.2-2): the account's corporate action lines, owner only (broker-virtual answers 404 otherwise). */
    @GetMapping("/api/v1/accounts/corporate-actions")
    fun corporateActions(@RequestParam accountId: String, request: HttpServletRequest): ResponseEntity<Any> =
        answer { mapOf("entries" to service.corporateActions(user(request), accountId)) }

    /** 계좌 초기화 (결정 B4, 09 4.2-1): the screen asks once more before calling. Refusals are 409 with a sentence to show. */
    @PostMapping("/api/v1/accounts/{accountId}/reset")
    fun reset(@PathVariable accountId: String, request: HttpServletRequest): ResponseEntity<Any> =
        answer { service.reset(user(request), accountId) }

    /** 장 마감 확정 사본 (03 6.1, 9.3): newest revision per trade date. Amounts are strings. */
    @GetMapping("/api/v1/accounts/daily")
    fun daily(
        @RequestParam accountId: String,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) from: LocalDate?,
        @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) to: LocalDate?,
        request: HttpServletRequest,
    ): ResponseEntity<Any> = answer { mapOf("closes" to daily.closes(user(request), accountId, from, to).map(DailyResponse::from)) }

    private fun user(request: HttpServletRequest) = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?

    private fun answer(block: () -> Any): ResponseEntity<Any> {
        val id = TraceIds.current()
        return try {
            ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-Id", id).body(block())
        } catch (exception: Exception) {
            val failure = exception as? AccountFailure ?: AccountFailure(AccountError.INTERNAL_ERROR)
            val status = when (failure.error) {
                AccountError.ACCOUNT_NOT_FOUND -> 404
                AccountError.LOGIN_REQUIRED -> 401
                AccountError.INVALID_RANGE -> 400
                AccountError.ACCOUNT_NOT_READY -> 503
                AccountError.RESET_MARKET_OPEN, AccountError.RESET_ALREADY_TODAY, AccountError.ACCOUNT_CLOSED -> 409
                AccountError.INTERNAL_ERROR -> 500
                else -> 502
            }
            ResponseEntity.status(status).cacheControl(CacheControl.noStore()).header("X-Request-Id", id)
                .body(ErrorBodies.of(failure.code, failure.message, traceId = id))
        }
    }
}
