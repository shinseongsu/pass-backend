package com.pass.admin.presentation

import com.pass.admin.application.AdminRefusal
import com.pass.admin.application.TargetAnswers
import com.pass.admin.application.port.TargetFailure
import com.pass.support.logging.ErrorBodies
import org.springframework.http.CacheControl
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

/** The shared error body `{code, message, traceId, requestId}` (02 6장) for every admin refusal. */
@RestControllerAdvice
class AdminErrors {
    @ExceptionHandler(AdminRefusal::class)
    fun refused(refusal: AdminRefusal): ResponseEntity<Map<String, Any?>> = body(refusal)

    /** A read (no audit) whose target failed. */
    @ExceptionHandler(TargetFailure::class)
    fun targetFailed(failure: TargetFailure): ResponseEntity<Map<String, Any?>> = body(TargetAnswers.refusal(failure).second)

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<Map<String, Any?>> = body(AdminRefusal.invalid("BAD_REQUEST"))

    private fun body(refusal: AdminRefusal) = ResponseEntity.status(refusal.status).cacheControl(CacheControl.noStore())
        .body(ErrorBodies.of(refusal.code, refusal.message))
}
