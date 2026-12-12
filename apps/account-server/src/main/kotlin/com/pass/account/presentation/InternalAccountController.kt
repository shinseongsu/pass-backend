package com.pass.account.presentation

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.daily.RiskSnapshotService
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import com.pass.support.logging.TraceIds
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController

/**
 * Server-to-server reads (03 6.3). Callers are limited by the allow list (`risk-server`); the account's owner is the signed
 * `X-Pass-User-Id` the caller forwards, so a server can only read the account of the user it is acting for.
 */
@RestController
class InternalAccountController(private val snapshots: RiskSnapshotService) {
    @GetMapping("/internal/v1/accounts/{accountId}/risk-snapshot")
    fun riskSnapshot(@PathVariable accountId: String, request: HttpServletRequest): ResponseEntity<Any> = try {
        ResponseEntity.ok(snapshots.snapshot(request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?, accountId.take(36)))
    } catch (exception: Exception) {
        val failure = exception as? AccountFailure ?: AccountFailure(AccountError.INTERNAL_ERROR)
        val status = when (failure.error) {
            AccountError.ACCOUNT_NOT_FOUND -> 404
            AccountError.LOGIN_REQUIRED -> 400
            AccountError.ACCOUNT_NOT_READY -> 503
            else -> 500
        }
        ResponseEntity.status(status).body(ErrorBodies.of(failure.code, failure.message, traceId = TraceIds.current()))
    }
}
