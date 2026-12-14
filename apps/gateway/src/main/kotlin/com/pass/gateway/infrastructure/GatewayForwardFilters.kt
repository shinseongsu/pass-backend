package com.pass.gateway.infrastructure

import com.pass.gateway.application.ExchangeAttributes
import com.pass.gateway.application.RouteModeService
import java.net.URI
import org.springframework.cloud.gateway.filter.GatewayFilterChain
import org.springframework.cloud.gateway.filter.GlobalFilter
import org.springframework.cloud.gateway.route.Route
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_REQUEST_URL_ATTR
import org.springframework.cloud.gateway.support.ServerWebExchangeUtils.GATEWAY_ROUTE_ATTR
import org.springframework.core.Ordered
import org.springframework.http.HttpHeaders
import org.springframework.stereotype.Component
import org.springframework.web.server.ServerWebExchange
import org.springframework.web.util.UriComponentsBuilder
import reactor.core.publisher.Mono

/** Order after RouteToRequestUrlFilter (10000) has set the upstream URL, before signing and sending. */
internal const val MIGRATION_ORDER = 10_100
internal const val COOKIE_ORDER = 10_200
internal const val SIGNING_ORDER = 10_300

/** Sends a migration route to its legacy or candidate server (RouteModeService). */
@Component
class MigrationRouteFilter(private val modes: RouteModeService) : GlobalFilter, Ordered {
    override fun getOrder() = MIGRATION_ORDER

    override fun filter(exchange: ServerWebExchange, chain: GatewayFilterChain): Mono<Void> {
        val route = exchange.getAttribute<Route>(GATEWAY_ROUTE_ATTR)
        val url = exchange.getAttribute<URI>(GATEWAY_REQUEST_URL_ATTR)
        val target = route?.let { modes.target(it.id) }
        if (url != null && target != null) {
            exchange.attributes[GATEWAY_REQUEST_URL_ATTR] = UriComponentsBuilder.fromUri(url)
                .scheme(target.scheme).host(target.host).port(target.port).build(true).toUri()
        }
        return chain.filter(exchange)
    }
}

/**
 * Login cookies go to auth-server only; no other server ever sees them (02 6.1.2). auth-server also gets the
 * browser's IP (for lockout and device records); admin-server gets it masked for its audit lines.
 * The two kinds of login never mix (사용자 결정 2026-12-14, three entrances): operator login (`auth-admin`) gets only the
 * `pass_admin_*` cookies, customer login only the others. localhost:3000 and :3003 share cookies (ports do not separate them).
 */
@Component
class CookieScopeFilter : GlobalFilter, Ordered {
    override fun getOrder() = COOKIE_ORDER

    override fun filter(exchange: ServerWebExchange, chain: GatewayFilterChain): Mono<Void> {
        val route = exchange.getAttribute<Route>(GATEWAY_ROUTE_ATTR)
        val auth = route != null && route.id.startsWith(AUTH_ROUTE_PREFIX)
        val admin = route?.id == ADMIN_ROUTE || route?.id == ADMIN_SLOW_ROUTE
        val request = exchange.request.mutate().headers {
            if (auth) it.set(CLIENT_IP_HEADER, ExchangeAttributes.clientIp(exchange))
            val operatorLogin = route?.id == AUTH_ADMIN_ROUTE
            val kept = if (!auth) emptyList()
                else exchange.request.cookies.values.flatten().filter { c -> c.name.startsWith(ADMIN_COOKIE_PREFIX) == operatorLogin }
            if (kept.isEmpty()) it.remove(HttpHeaders.COOKIE) else it.set(HttpHeaders.COOKIE, kept.joinToString("; ") { c -> "${c.name}=${c.value}" })
            // admin-server keeps a masked IP in its audit lines (02 6.1.2, 아키텍처 E-12); nobody else gets one.
            if (admin) it.set(CLIENT_IP_MASKED_HEADER, maskIp(ExchangeAttributes.clientIp(exchange)))
        }.build()
        return chain.filter(exchange.mutate().request(request).build())
    }

    companion object {
        const val AUTH_ROUTE_PREFIX = "auth-"
        const val AUTH_ADMIN_ROUTE = "auth-admin"
        const val ADMIN_COOKIE_PREFIX = "pass_admin_"
        const val ADMIN_ROUTE = "admin"
        const val ADMIN_SLOW_ROUTE = "admin-kis-balance"
        const val CLIENT_IP_HEADER = "X-Pass-Client-Ip"
        const val CLIENT_IP_MASKED_HEADER = "X-Pass-Client-Ip-Masked"

        /** `192.168.0.x`, or the first three IPv6 groups followed by `:x` (same as auth's ClientNetwork). */
        fun maskIp(ip: String): String = when {
            ip.contains('.') && !ip.contains(':') -> ip.substringBeforeLast('.') + ".x"
            ip.contains(':') -> ip.split(':').filter { it.isNotEmpty() }.take(3).joinToString(":") + ":x"
            else -> "unknown"
        }
    }
}
