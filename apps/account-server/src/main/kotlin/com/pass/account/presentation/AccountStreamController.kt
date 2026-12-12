package com.pass.account.presentation

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.stream.AccountStreamChannel
import com.pass.account.application.stream.AccountStreamHub
import com.pass.account.domain.AccountSnapshot
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.support.logging.ErrorBodies
import com.pass.support.logging.TraceIds
import jakarta.servlet.http.HttpServletRequest
import jakarta.servlet.http.HttpServletResponse
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

/**
 * `GET /api/v1/accounts/stream?accountId=` (03 6.2): the signed user's account as SSE. Another user's account is a plain
 * 404 before the stream starts. The gateway route `account-stream` has no answer time limit and no retry (02 6.1.4).
 */
@RestController
class AccountStreamController(private val hub: AccountStreamHub) {
    @GetMapping("/api/v1/accounts/stream", produces = [MediaType.TEXT_EVENT_STREAM_VALUE, MediaType.APPLICATION_JSON_VALUE])
    fun stream(@RequestParam accountId: String, request: HttpServletRequest, response: HttpServletResponse): Any {
        val user = request.getAttribute(InternalAuthFilter.USER_ATTRIBUTE) as String?
            ?: return refuse(AccountFailure(AccountError.LOGIN_REQUIRED), 401)
        val emitter = SseEmitter(0L)
        val channel = EmitterChannel(emitter)
        try {
            hub.open(user, accountId.take(36), channel)
        } catch (failure: AccountFailure) {
            return refuse(failure, if (failure.error == AccountError.ACCOUNT_NOT_FOUND) 404 else 503)
        }
        // Same headers as the market stream (04 6.5): no proxy or compressor may hold events back.
        response.setHeader("Cache-Control", "no-store, no-transform")
        response.setHeader("X-Accel-Buffering", "no")
        emitter.onCompletion { hub.disconnected(channel) }
        emitter.onTimeout { hub.disconnected(channel) }
        emitter.onError { hub.disconnected(channel) }
        return emitter
    }

    private fun refuse(failure: AccountFailure, status: Int): ResponseEntity<Any> = ResponseEntity.status(status)
        .cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
        .body(ErrorBodies.of(failure.code, failure.message, traceId = TraceIds.current()))

    /** Balances go out in the screen's answer shape ([AccountResponse]); everything else as given. */
    private class EmitterChannel(private val emitter: SseEmitter) : AccountStreamChannel {
        override fun send(event: String, data: Any): Boolean = try {
            val body = if (data is AccountSnapshot) AccountResponse.from(data) else data
            emitter.send(SseEmitter.event().name(event).data(body, MediaType.APPLICATION_JSON))
            true
        } catch (_: Exception) {
            false
        }

        override fun close() = runCatching { emitter.complete() }.let { }
    }
}
