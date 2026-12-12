package com.pass.gateway.presentation

import com.pass.support.logging.TraceIds
import io.micrometer.tracing.handler.TracingObservationHandler
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.server.reactive.observation.ServerRequestObservationContext
import org.springframework.web.server.ServerWebExchange
import reactor.core.publisher.Mono
import tools.jackson.databind.json.JsonMapper

/** Error bodies made by the gateway itself: `{code, message, traceId, requestId}` (02 6장 공통 오류 형식). */
object GatewayErrors {
    private const val TRACE_ATTRIBUTE = "pass.traceId"
    const val ERROR_CODE_ATTRIBUTE = "pass.errorCode"
    private val mapper = JsonMapper()

    /** The request's trace ID: the one Micrometer started for this request, shared with every server it reaches. */
    fun traceId(exchange: ServerWebExchange): String = exchange.getAttribute<String>(TRACE_ATTRIBUTE)
        ?: (ServerRequestObservationContext.findCurrent(exchange.attributes).orElse(null)
            ?.get<TracingObservationHandler.TracingContext>(TracingObservationHandler.TracingContext::class.java)
            ?.span?.context()?.traceId()
            ?: TraceIds.newId()).also { exchange.attributes[TRACE_ATTRIBUTE] = it }

    fun write(exchange: ServerWebExchange, status: HttpStatus, code: String, message: String, retryAfterSeconds: Long? = null): Mono<Void> {
        val response = exchange.response
        if (response.isCommitted) return Mono.empty()
        val traceId = traceId(exchange)
        exchange.attributes[ERROR_CODE_ATTRIBUTE] = code
        response.statusCode = status
        response.headers.contentType = MediaType.APPLICATION_JSON
        response.headers.setCacheControl("no-store")
        if (retryAfterSeconds != null) response.headers.set("Retry-After", retryAfterSeconds.toString())
        val body = mapper.writeValueAsBytes(mapOf("code" to code, "message" to message, "traceId" to traceId, "requestId" to traceId))
        return response.writeWith(Mono.just(response.bufferFactory().wrap(body)))
    }
}
