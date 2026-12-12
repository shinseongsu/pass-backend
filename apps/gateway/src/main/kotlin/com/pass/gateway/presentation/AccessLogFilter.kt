package com.pass.gateway.presentation

import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.cloud.gateway.route.Route
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR
import org.springframework.core.Ordered
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.server.WebFilter
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono
import reactor.core.publisher.SignalType

/**
 * One line per request at the entrance: method, path (never the query string), route, status, duration.
 * Rejections made by the gateway (`errorClass`) are logged here too, with the same traceId as the servers.
 */
@Component
class AccessLogFilter : WebFilter, Ordered {
    private val log = LoggerFactory.getLogger("gateway.access")

    override fun getOrder() = Ordered.HIGHEST_PRECEDENCE + 105

    override fun filter(exchange: ServerWebExchange, chain: WebFilterChain): Mono<Void> {
        val started = System.nanoTime()
        return chain.filter(exchange).doFinally { signal ->
            // A browser that went away before the answer: no status was sent, so none is claimed.
            val cancelled = signal == SignalType.CANCEL && !exchange.response.isCommitted
            val status = exchange.response.statusCode?.value() ?: 200
            val builder = if (status >= 500 && !cancelled) log.atWarn() else log.atInfo()
            builder.field("event", "gateway.request.completed")
                .field("result", if (cancelled) "cancelled" else if (status < 400) "ok" else "failed")
                .field("traceId", GatewayErrors.traceId(exchange))
                .field("method", exchange.request.method.name())
                .field("target", exchange.request.path.value())
                .field("route", exchange.getAttribute<Route>(GATEWAY_ROUTE_ATTR)?.id ?: "none")
                .field("httpStatus", if (cancelled) null else status)
                .field("durationMs", (System.nanoTime() - started) / 1_000_000)
            exchange.getAttribute<String>(GatewayErrors.ERROR_CODE_ATTRIBUTE)?.let { builder.field("errorClass", it) }
            builder.log("gateway.request.completed")
        }
    }
}
