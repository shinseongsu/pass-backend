package com.pass.instrument.presentation

import com.pass.instrument.application.ReferenceFailure
import com.pass.support.logging.ErrorBodies
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MissingServletRequestParameterException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException

/** `{code, message, traceId, requestId}` like every other server (02 6장 공통 오류 형식). */
@RestControllerAdvice
class ReferenceErrors {
    @ExceptionHandler(ReferenceFailure::class)
    fun refused(failure: ReferenceFailure) = body(failure.status, failure.code, failure.message)

    @ExceptionHandler(MissingServletRequestParameterException::class, MethodArgumentTypeMismatchException::class)
    fun badInput() = body(400, "BAD_REQUEST", "요청 값을 확인해 주세요.")

    private fun body(status: Int, code: String, message: String): ResponseEntity<Map<String, Any?>> =
        ResponseEntity.status(status).body(ErrorBodies.of(code, message))
}
