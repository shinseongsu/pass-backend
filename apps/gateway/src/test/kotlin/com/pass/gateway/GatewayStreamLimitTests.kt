package com.pass.gateway

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/** The stream entrance caps how many streams it relays at once (02 6.1.4, 사용자 결정 2026-12-14); a closed one frees its place. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestAuth.Beans::class)
@ActiveProfiles("stream")
class GatewayStreamLimitTests {
    companion object {
        /** Pings every 100 ms until the gateway hangs up. */
        private val stub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { exchange ->
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                runCatching { exchange.responseBody.use { out -> repeat(300) { out.write(": ping\n\n".toByteArray()); out.flush(); Thread.sleep(100) } } }
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.env.enabled") { "false" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(ByteArray(32) { 9 }) }
            registry.add("management.server.port") { "0" }
            registry.add("pass.gateway.sse.max-open-streams") { "1" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].id") { "market-stream" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].uri") { "http://127.0.0.1:${stub.address.port}" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].predicates[0]") { "Path=/api/v1/market/stream" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].metadata.response-timeout") { "-1" }
        }
    }

    @LocalServerPort var port = 0
    private val http = HttpClient.newHttpClient()

    private fun open(): HttpResponse<java.io.InputStream> = http.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/market/stream")).header("Cookie", "pass_at=${TestAuth.token(sessionId = "cap")}").build(),
        HttpResponse.BodyHandlers.ofInputStream(),
    )

    @Test
    fun `the stream over the cap gets 503 STREAMS_FULL and a closed stream frees its place`() {
        val first = open()
        assertEquals(200, first.statusCode())
        first.body().read(ByteArray(8))
        val second = open()
        assertEquals(503, second.statusCode())
        assertTrue(String(second.body().readAllBytes()).contains("STREAMS_FULL"))
        assertEquals("5", second.headers().firstValue("Retry-After").orElse(null))
        first.body().close()
        var third = open()
        repeat(20) { if (third.statusCode() == 503) { Thread.sleep(200); third = open() } }
        assertEquals(200, third.statusCode())
        third.body().close()
    }
}
