package com.pass.gateway.infrastructure

import com.pass.gateway.application.ExchangeAttributes
import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSecret
import com.pass.support.internalapi.InternalSignature
import java.net.URI
import java.time.Clock
import org.springframework.beans.factory.annotation.Value
import org.springframework.cloud.gateway.filter.GatewayFilterChain
import org.springframework.cloud.gateway.filter.GlobalFilter
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR
import org.springframework.core.Ordered
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.core.io.buffer.DataBufferUtils
import org.springframework.core.io.buffer.DefaultDataBufferFactory
import org.springframework.http.HttpMethod
import org.springframework.http.server.reactive.ServerHttpRequestDecorator
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono

/**
 * Signs every forwarded request like any internal call (01-공통-인프라.md 6.2), so servers behind the gateway
 * can require that their public API comes only from here and trust the user header.
 * The signature covers the exact upstream path and query that the server will see.
 */
@Component
class InternalSigningFilter(
    private val secret: InternalSecret,
    @Value("\${spring.application.name}") private val caller: String,
    private val clock: Clock = Clock.systemUTC(),
) : GlobalFilter, Ordered {
    override fun getOrder() = SIGNING_ORDER

    override fun filter(exchange: ServerWebExchange, chain: GatewayFilterChain): Mono<Void> {
        val method = exchange.request.method
        if (method == HttpMethod.GET || method == HttpMethod.HEAD || method == HttpMethod.OPTIONS) {
            return chain.filter(signed(exchange, ByteArray(0)))
        }
        // Bodies are small JSON requests; read once, sign, then replay the same bytes upstream.
        return DataBufferUtils.join(exchange.request.body)
            .map { buffer -> ByteArray(buffer.readableByteCount()).also { buffer.read(it); DataBufferUtils.release(buffer) } }
            .defaultIfEmpty(ByteArray(0))
            .flatMap { body ->
                val signedExchange = signed(exchange, body)
                val replay = object : ServerHttpRequestDecorator(signedExchange.request) {
                    override fun getBody(): Flux<DataBuffer> = Flux.defer { Flux.just<DataBuffer>(DefaultDataBufferFactory.sharedInstance.wrap(body)) }
                }
                chain.filter(signedExchange.mutate().request(replay).build())
            }
    }

    private fun signed(exchange: ServerWebExchange, body: ByteArray): ServerWebExchange {
        val upstream = exchange.getAttribute<URI>(GATEWAY_REQUEST_URL_ATTR) ?: exchange.request.uri
        val pathAndQuery = upstream.rawPath + (upstream.rawQuery?.let { "?$it" } ?: "")
        val timestamp = clock.instant().epochSecond
        // The user checked at the entrance; signed together with the request so servers can trust it (02 6.1.2).
        val userId = ExchangeAttributes.principal(exchange)?.userId
        val signature = InternalSignature.sign(secret.key, caller, timestamp, exchange.request.method.name(), pathAndQuery, body, userId)
        val request = exchange.request.mutate().headers {
            if (userId != null) it.set(InternalHeaders.USER_ID, userId) else it.remove(InternalHeaders.USER_ID)
            it.set(InternalHeaders.CALLER, caller)
            it.set(InternalHeaders.TIMESTAMP, timestamp.toString())
            it.set(InternalHeaders.SIGNATURE, signature)
        }.build()
        return exchange.mutate().request(request).build()
    }
}
