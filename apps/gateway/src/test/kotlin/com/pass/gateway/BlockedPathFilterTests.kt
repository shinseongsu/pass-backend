package com.pass.gateway

import com.pass.gateway.presentation.BlockedPathFilter
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.mock.http.server.reactive.MockServerHttpRequest
import org.springframework.mock.web.server.MockServerWebExchange
import org.springframework.web.server.WebFilterChain
import reactor.core.publisher.Mono

/** 02 6.1.8 + 10단계: `/actuator` only on the management port (Prometheus), never on the entrance; `/internal` never. */
class BlockedPathFilterTests {
    private val filter = BlockedPathFilter(18090)

    private fun status(path: String, port: Int): Int? {
        val exchange = MockServerWebExchange.from(MockServerHttpRequest.get(path).localAddress(InetSocketAddress("127.0.0.1", port)))
        var passed = false
        filter.filter(exchange, WebFilterChain { passed = true; Mono.empty() }).block()
        return if (passed) null else exchange.response.statusCode?.value()
    }

    @Test
    fun `actuator passes on the management port only`() {
        assertEquals(null, status("/actuator/prometheus", 18090))
        assertEquals(404, status("/actuator/prometheus", 8080))
        assertEquals(404, status("/internal/v1/broker/accounts", 18090))
        assertEquals(null, status("/api/v1/accounts", 8080))
    }
}
