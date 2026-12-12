package com.pass.account.presentation

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.BrokerKeyOwners
import com.pass.account.application.QueryAccountService
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import com.pass.support.logging.TraceIds
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/** KIS paper balance of the key owner (03 0장). Only the configured key owners see it; others get 404 (C1). */
@RestController
class AccountController(private val service: QueryAccountService, private val owners: BrokerKeyOwners) {
    @GetMapping("/api/account")
    fun account(@RequestParam(required = false) environment: String?, request: HttpServletRequest): ResponseEntity<Any> {
        // The request ID shown to the user is the trace ID found in every server log for this request.
        val id = TraceIds.current()
        if (!owners.isOwner(request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?)) {
            // Same answer as a path that does not exist: no hint that a broker account is behind it.
            return ResponseEntity.status(404).cacheControl(CacheControl.noStore()).header("X-Request-Id", id)
                .body(ErrorBodies.of("NOT_FOUND", "요청한 주소를 찾을 수 없습니다.", traceId = id))
        }
        return try {
            val response = AccountResponse.from(service.query(environment, id))
            ResponseEntity.ok().cacheControl(CacheControl.noStore()).header("X-Request-Id", id).body(response)
        } catch (exception: Exception) {
            val failure = exception as? AccountFailure ?: AccountFailure(AccountError.INTERNAL_ERROR)
            ResponseEntity.status(status(failure.error)).cacheControl(CacheControl.noStore()).header("X-Request-Id", id)
                .body(ErrorBodies.of(failure.code, failure.message, traceId = id))
        }
    }

    private fun status(error: AccountError): Int = when (error) {
        AccountError.INVALID_ENVIRONMENT -> 400
        AccountError.CONFIGURATION_REQUIRED, AccountError.CONFIGURATION_INVALID -> 503
        AccountError.RATE_LIMITED -> 429
        AccountError.INTERNAL_ERROR -> 500
        else -> 502
    }
}
