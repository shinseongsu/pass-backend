package com.pass.auth.presentation

import com.pass.auth.application.AuthFailure
import com.pass.support.logging.TraceIds
import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.data.redis.RedisConnectionFailureException
import org.springframework.http.HttpHeaders
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice

/** `{code, message, traceId, requestId}` like the gateway's own errors (02-입구-인증-관리.md 6장). */
@RestControllerAdvice
class AuthErrorHandler {
    private val log = LoggerFactory.getLogger("auth.error")

    @ExceptionHandler(AuthFailure::class)
    fun refused(failure: AuthFailure): ResponseEntity<Map<String, Any>> {
        val extra = buildMap<String, Any> { failure.lockedUntil?.let { put("lockedUntil", it.toString()) } }
        val response = body(failure.status, failure.code, failure.message, extra)
        return failure.retryAfterSeconds?.let { seconds ->
            ResponseEntity.status(failure.status).header(HttpHeaders.RETRY_AFTER, seconds.toString()).body(response.body)
        } ?: response
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun unreadable(): ResponseEntity<Map<String, Any>> = body(400, "BAD_REQUEST", "요청 형식이 올바르지 않습니다.")

    // MySQL or Redis down: login is refused, never guessed (02 10장).
    @ExceptionHandler(DataAccessException::class, RedisConnectionFailureException::class)
    fun unavailable(failure: RuntimeException): ResponseEntity<Map<String, Any>> {
        log.atError().field("event", "auth.store.unavailable").field("result", "failed").field("errorClass", failure.javaClass.simpleName)
            .log("auth.store.unavailable")
        return body(503, "AUTH_UNAVAILABLE", "로그인 서비스를 잠시 사용할 수 없습니다.")
    }

    private fun body(status: Int, code: String, message: String, extra: Map<String, Any> = emptyMap()): ResponseEntity<Map<String, Any>> {
        val traceId = TraceIds.current()
        return ResponseEntity.status(status).header(HttpHeaders.CACHE_CONTROL, "no-store")
            .body(mapOf("code" to code, "message" to message, "traceId" to traceId, "requestId" to traceId) + extra)
    }
}
