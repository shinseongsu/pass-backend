package com.pass.gateway.presentation

import com.pass.gateway.application.AccessCheck
import com.pass.gateway.application.ExchangeAttributes
import com.pass.gateway.application.GatewaySettings
import com.pass.gateway.application.Principal
import com.pass.support.logging.field
import io.micrometer.core.instrument.MeterRegistry
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeoutException
import org.reactivestreams.Publisher
import org.slf4j.LoggerFactory
import org.springframework.core.Ordered
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.http.HttpStatus
import org.springframework.http.server.reactive.ServerHttpResponseDecorator
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

/**
 * SSE relay rules (02 6.1.4, 아키텍처 점검 R-4): while a stream is open the gateway re-checks the login every
 * [GatewaySettings.Sse.sessionCheckInterval]; a logged-out or expired session gets one `event: auth-expired` and the
 * stream is closed. A stream whose server sent nothing (not even `: ping`) for [GatewaySettings.Sse.heartbeatTimeout]
 * is closed too. Closing here also cancels the upstream connection, so the SSE server drops the stream.
 */
@Component
class SseGuardFilter(private val access: AccessCheck, private val settings: GatewaySettings, meters: MeterRegistry) : WebFilter, Ordered {
    private val log = LoggerFactory.getLogger("gateway.sse")
    /** Streams relayed right now; capped by [GatewaySettings.Sse.maxOpenStreams] on the stream entrance. */
    private val open = AtomicInteger().also { meters.gauge("pass_gateway_sse_open", it) }

    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE + 140

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val principal = ExchangeAttributes.principal(exchange)
        if (principal == null || ExchangeAttributes.path(exchange) !in settings.sse.paths) return chain.filter(exchange)
        val limit = settings.sse.maxOpenStreams
        if (open.incrementAndGet() > limit && limit > 0) {
            open.decrementAndGet()
            closed("streams-full")
            return GatewayErrors.write(exchange, HttpStatus.SERVICE_UNAVAILABLE, "STREAMS_FULL", "실시간 연결이 많습니다. 잠시 후 다시 연결해 주세요.", 5)
        }
        val response = exchange.response
        val guarded = object : ServerHttpResponseDecorator(response) {
            override fun writeWith(body: Publisher<out DataBuffer>): Mono<Void> =
                super.writeWith(guard(Flux.from(body).map { it as DataBuffer }, principal) { expired() })

            override fun writeAndFlushWith(body: Publisher<out Publisher<out DataBuffer>>): Mono<Void> =
                super.writeAndFlushWith(guard(Flux.from(body).map { Flux.from(it).map { b -> b as DataBuffer } }, principal) { Flux.just(expired()) })

            private fun expired(): DataBuffer = response.bufferFactory().wrap(AUTH_EXPIRED)
        }
        return chain.filter(exchange.mutate().response(guarded).build()).doFinally { open.decrementAndGet() }
    }

    private fun <T : Any> guard(upstream: Flux<T>, principal: Principal, expired: () -> T): Flux<T> {
        val sse = settings.sse
        return upstream.timeout(sse.heartbeatTimeout)
            .onErrorResume(TimeoutException::class.java) { closed("heartbeat-timeout"); Flux.empty() }
            .publish { shared ->
                val ended = Flux.interval(sse.sessionCheckInterval)
                    .concatMap { access.stillValid(principal) }
                    .filter { valid -> !valid }
                    .take(1)
                    .map { closed("auth-expired"); Ended as Any }
                    .takeUntilOther(shared.then())
                Flux.merge(shared.map { it as Any }, ended)
            }
            .takeUntil { it === Ended }
            .map { if (it === Ended) expired() else @Suppress("UNCHECKED_CAST") (it as T) }
    }

    private fun closed(reason: String) {
        log.atInfo().field("event", "gateway.sse.closed").field("result", "closed").field("reason", reason).log("gateway.sse.closed")
    }

    private object Ended

    private companion object {
        val AUTH_EXPIRED = "event: auth-expired\ndata: {}\n\n".toByteArray()
    }
}
