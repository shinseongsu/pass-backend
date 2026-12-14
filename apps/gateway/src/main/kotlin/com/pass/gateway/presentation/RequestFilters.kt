package com.pass.gateway.presentation

import com.pass.gateway.application.GatewaySettings
import com.pass.gateway.application.Access
import com.pass.gateway.application.AccessCheck
import com.pass.gateway.application.ExchangeAttributes
import com.pass.gateway.application.RateLimiter
import com.pass.gateway.domain.AccessPolicy
import com.pass.gateway.domain.InboundHeaderPolicy
import com.pass.gateway.domain.RateLimitBucket
import com.pass.gateway.domain.RateLimitDecision
import com.pass.gateway.domain.Requirement
import com.pass.support.logging.field
import io.micrometer.core.instrument.MeterRegistry
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.core.Ordered
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.server.PathContainer
import org.springframework.http.server.reactive.HttpHandler
import org.springframework.http.server.reactive.HttpHandlerDecoratorFactory
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import org.springframework.web.util.pattern.PathPatternParser
import reactor.core.publisher.Mono

/**
 * Runs before WebFlux starts tracing, so a `traceparent` (or any server-only header) sent by a browser is
 * dropped and every request gets a fresh trace (02 6.1.2 "브라우저에서 온 traceparent는 무시").
 */
@Component
class InboundHeaderSanitizer : HttpHandlerDecoratorFactory {
    override fun apply(handler: HttpHandler): HttpHandler = HttpHandler { request, response ->
        val clean = request.mutate().headers { headers -> headers.headerNames().filter(InboundHeaderPolicy::isServerOnly).forEach(headers::remove) }.build()
        handler.handle(clean, response)
    }
}

/** Returns the trace ID on every response, under the new and the existing header name. */
@Component
class TraceHeaderFilter : WebFilter, Ordered {
    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE + 100

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val traceId = GatewayErrors.traceId(exchange)
        exchange.response.beforeCommit {
            exchange.response.headers.set("X-Trace-Id", traceId)
            if (!exchange.response.headers.containsHeader("X-Request-Id")) exchange.response.headers.set("X-Request-Id", traceId)
            Mono.empty()
        }
        return chain.filter(exchange)
    }
}

/**
 * The internal and actuator paths never pass through the entrance (02 6.1.8). WebFlux applies this filter to the separate
 * management port too, so `/actuator` is let through only for a request that arrived on that port (127.0.0.1:18090, where
 * Prometheus reads it — 08 11.1, 10단계); on the entrance port it stays 404.
 * Paths this entrance does not serve ([GatewaySettings.Paths]: user, stream or admin) are 404 here too, before any login check.
 */
@Component
class BlockedPathFilter(
    @Value("\${management.server.port:-1}") private val managementPort: Int,
    settings: GatewaySettings,
) : WebFilter, Ordered {
    private val include = settings.paths.include.map(PathPatternParser.defaultInstance::parse)
    private val exclude = settings.paths.exclude.map(PathPatternParser.defaultInstance::parse)

    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE + 110

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = ExchangeAttributes.path(exchange)
        val management = managementPort > 0 && exchange.request.localAddress?.port == managementPort
        if (management && path.startsWith("/actuator")) return chain.filter(exchange)
        val blocked = path.startsWith("/internal/") || path == "/internal" || path.startsWith("/actuator") || !serves(path)
        return if (blocked) notFound(exchange) else chain.filter(exchange)
    }

    private fun serves(path: String): Boolean {
        val container = PathContainer.parsePath(path)
        return (include.isEmpty() || include.any { it.matches(container) }) && exclude.none { it.matches(container) }
    }
}

/** Writes must come from our own screens: blocks cross-site request forgery with cookies (02 6.1.7). */
@Component
class OriginCheckFilter(private val settings: GatewaySettings) : WebFilter, Ordered {
    private val reads = setOf(HttpMethod.GET, HttpMethod.HEAD, HttpMethod.OPTIONS)

    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE + 120

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        if (exchange.request.method in reads) return chain.filter(exchange)
        if (AccessPolicy.crossSiteWriteAllowed(exchange.request.method.name(), ExchangeAttributes.path(exchange))) return chain.filter(exchange)
        val origin = exchange.request.headers.origin
        val admin = ExchangeAttributes.path(exchange).startsWith("/admin/v1")
        val allowed = if (admin) settings.adminOrigins else settings.allowedOrigins
        return if (origin != null && origin in allowed) chain.filter(exchange)
        else GatewayErrors.write(exchange, HttpStatus.FORBIDDEN, "ORIGIN_REJECTED", "허용되지 않은 화면에서 보낸 요청입니다.")
    }
}

/**
 * Login check (02 6.1.3). Runs before the rate limit so logged-in users are limited per user, not per IP.
 * The checked user is kept on the exchange and signed into the forwarded request.
 */
@Component
class AuthenticationFilter(private val access: AccessCheck, private val meters: MeterRegistry) : WebFilter, Ordered {
    private val log = LoggerFactory.getLogger("gateway.auth")

    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE + 125

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val request = exchange.request
        val cookie = { name: String -> request.cookies.getFirst(name)?.value?.takeIf { it.isNotBlank() } }
        return access.check(request.method.name(), ExchangeAttributes.path(exchange), cookie).flatMap { result ->
            when (result) {
                is Access.Granted -> {
                    result.principal?.let { exchange.attributes[ExchangeAttributes.PRINCIPAL] = it }
                    chain.filter(exchange)
                }
                is Access.Denied -> {
                    meters.counter("pass_gateway_auth_rejected_total", "reason", result.code).increment()
                    log.atInfo().field("event", "gateway.auth.rejected").field("result", "rejected").field("reason", result.code)
                        .field("target", request.path.value()).log("gateway.auth.rejected")
                    GatewayErrors.write(exchange, HttpStatus.valueOf(result.status), result.code, result.message)
                }
            }
        }
    }
}

/** Per-IP limits before login, per-user limits after (02 5.1). */
@Component
class RateLimitFilter(private val limiter: RateLimiter, private val meters: MeterRegistry) : WebFilter, Ordered {
    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE + 130

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val path = ExchangeAttributes.path(exchange)
        val principal = ExchangeAttributes.principal(exchange)
        val (bucket, subject) = when {
            path == "/api/v1/auth/login" -> RateLimitBucket.LOGIN to ExchangeAttributes.clientIp(exchange)
            path == "/admin/v1/auth/login" -> RateLimitBucket.ADMIN_LOGIN to ExchangeAttributes.clientIp(exchange)
            path == "/api/v1/auth/refresh" -> RateLimitBucket.REFRESH to ExchangeAttributes.clientIp(exchange)
            principal == null -> RateLimitBucket.ANON to ExchangeAttributes.clientIp(exchange)
            exchange.request.method == HttpMethod.GET -> RateLimitBucket.READ to principal.userId
            principal.requirement == Requirement.OPERATOR -> RateLimitBucket.ADMIN to principal.userId
            // Orders and cancels (02 5.1 `order`): their own, smaller bucket, per minute and per second.
            path == "/api/v1/orders" || path.startsWith("/api/v1/orders/") -> RateLimitBucket.ORDER to principal.userId
            else -> RateLimitBucket.WRITE to principal.userId
        }
        val perSecond = if (bucket == RateLimitBucket.ORDER) limiter.checkOrderSecond(subject)
            else Mono.just(RateLimitDecision(true, 0))
        return perSecond.flatMap { second -> if (second.allowed) limiter.check(bucket, subject) else Mono.just(second) }.flatMap { decision ->
            if (decision.allowed) chain.filter(exchange)
            else {
                meters.counter("pass_gateway_rate_limited_total", "bucket", bucket.name.lowercase().replace('_', '-')).increment()
                GatewayErrors.write(exchange, HttpStatus.TOO_MANY_REQUESTS, "RATE_LIMITED", "요청이 많습니다. 잠시 후 다시 시도해 주세요.", decision.retryAfterSeconds)
            }
        }
    }
}

internal fun notFound(exchange: ServerWebExchange): Mono<Void> =
    GatewayErrors.write(exchange, HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 주소를 찾을 수 없습니다.")
