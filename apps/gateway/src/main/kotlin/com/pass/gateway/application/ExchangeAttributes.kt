package com.pass.gateway.application

import org.springframework.http.server.PathContainer
import org.springframework.web.server.ServerWebExchange

/** Values the entrance filters work out once and later filters reuse. */
object ExchangeAttributes {
    const val PRINCIPAL = "pass.principal"
    const val CLIENT_IP = "pass.clientIp"

    fun principal(exchange: ServerWebExchange): Principal? = exchange.getAttribute(PRINCIPAL)

    /**
     * The path as the route table sees it: each segment percent-decoded and without `;params`.
     * Every path rule (login, Origin, blocked paths, rate limit) uses this, so `/%61pi/...` or `/api;x/...`
     * cannot reach a route while skipping its rule (보안 점검 2026-12-09).
     */
    fun path(exchange: ServerWebExchange): String = exchange.getAttribute(PATH) ?: run {
        exchange.request.path.pathWithinApplication().elements().joinToString("") { element ->
            if (element is PathContainer.PathSegment) element.valueToMatch() else element.value()
        }.also { exchange.attributes[PATH] = it }
    }

    private const val PATH = "pass.path"

    /**
     * The browser's IP. `X-Forwarded-For` is trusted only from the local Next.js server (02 6.1.2 4),
     * and then only the entry it added itself (the right-most one).
     */
    fun clientIp(exchange: ServerWebExchange): String = exchange.getAttribute(CLIENT_IP) ?: run {
        val remote = exchange.request.remoteAddress?.address
        val forwarded = exchange.request.headers.getFirst("X-Forwarded-For")
        val ip = if (remote != null && remote.isLoopbackAddress && !forwarded.isNullOrBlank()) forwarded.split(",").last().trim()
        else remote?.hostAddress ?: "unknown"
        ip.also { exchange.attributes[CLIENT_IP] = it }
    }
}
