package com.pass.gateway

import com.pass.gateway.application.SessionState
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/** SSE relay rules of 02 6.1.4 (아키텍처 점검 R-4): logout closes an open stream, a silent upstream is cut. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestAuth.Beans::class)
@ExtendWith(OutputCaptureExtension::class)
@ActiveProfiles("stream")
class GatewaySseTests {
    companion object {
        private val key = ByteArray(32) { 5 }
        val upstreamClosed = CopyOnWriteArrayList<String>()

        /** `/api/v1/market/stream` pings every 100 ms until the gateway hangs up; `/api/v1/accounts/stream` pings once. */
        private val stub = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            executor = Executors.newCachedThreadPool()
            createContext("/") { exchange ->
                exchange.responseHeaders.add("Content-Type", "text/event-stream")
                exchange.sendResponseHeaders(200, 0)
                val chatty = exchange.requestURI.path.endsWith("/market/stream")
                try {
                    exchange.responseBody.use { out ->
                        repeat(if (chatty) 600 else 1) { out.write(": ping\n\n".toByteArray()); out.flush(); Thread.sleep(100) }
                        if (!chatty) Thread.sleep(10_000)
                    }
                } catch (_: Exception) {
                    upstreamClosed += exchange.requestURI.path
                }
            }
            start()
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val upstream = "http://127.0.0.1:${stub.address.port}"
            registry.add("pass.env.enabled") { "false" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(key) }
            registry.add("management.server.port") { "0" }
            registry.add("pass.gateway.sse.session-check-interval") { "200ms" }
            registry.add("pass.gateway.sse.heartbeat-timeout") { "1s" }
            listOf("market-stream" to "/api/v1/market/stream", "accounts-stream" to "/api/v1/accounts/stream").forEachIndexed { i, (id, path) ->
                registry.add("spring.cloud.gateway.server.webflux.routes[$i].id") { id }
                registry.add("spring.cloud.gateway.server.webflux.routes[$i].uri") { upstream }
                registry.add("spring.cloud.gateway.server.webflux.routes[$i].predicates[0]") { "Path=$path" }
                registry.add("spring.cloud.gateway.server.webflux.routes[$i].metadata.response-timeout") { "-1" }
            }
        }
    }

    @LocalServerPort var port = 0
    @org.springframework.beans.factory.annotation.Autowired lateinit var context: org.springframework.context.ApplicationContext
    private val http = HttpClient.newHttpClient()

    /** Reads the stream until it ends (or 8 s pass) and returns its lines; [during] runs once the first ping arrived. */
    private fun read(path: String, sessionId: String, during: () -> Unit = {}): List<String> {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .header("Cookie", "pass_at=${TestAuth.token(sessionId = sessionId)}").build()
        val response = http.send(request, HttpResponse.BodyHandlers.ofLines())
        assertEquals(200, response.statusCode())
        val lines = CopyOnWriteArrayList<String>()
        val done = CompletableFuture.runAsync {
            response.body().forEach { line -> if (lines.isEmpty() && line.startsWith(":")) during(); lines += line }
        }
        runCatching { done.get(8, TimeUnit.SECONDS) }
        return lines
    }

    @Test
    fun `logging out closes an open stream with auth-expired`() {
        val lines = read("/api/v1/market/stream", "sse-logout") { TestAuth.sessions["sse-logout"] = SessionState.REVOKED }
        assertTrue("event: auth-expired" in lines, lines.toString())
        assertTrue(lines.count { it == ": ping" } < 60, "closed within about a second, not after the upstream's 60 s")
        Thread.sleep(300)
        assertTrue("/api/v1/market/stream" in upstreamClosed, "the upstream connection is cut as well")
    }

    @Test
    fun `a browser closing the stream leaves no tracing error, and Redis commands carry no Lettuce spans`(output: CapturedOutput) {
        val request = HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/market/stream"))
            .header("Cookie", "pass_at=${TestAuth.token(sessionId = "sse-close")}").build()
        val body = http.send(request, HttpResponse.BodyHandlers.ofInputStream()).body()
        body.read(ByteArray(16))
        body.close()
        Thread.sleep(1500)
        assertTrue("wasn't started" !in output.out, "closing an SSE stream must not log a tracing error")
        // The real cause (live run): a cancelled Lettuce command reports an error on a span it never started. Tests use
        // in-memory session stores, so guard the setting itself.
        assertTrue(!context.containsBean("lettuceObservation"), "Lettuce observation must stay excluded (application.yaml)")
    }

    @Test
    fun `a stream whose server stopped sending even pings is closed`() {
        val lines = read("/api/v1/accounts/stream", "sse-silent")
        assertEquals(listOf(": ping", ""), lines.filter { it.isNotEmpty() || lines.indexOf(it) < 2 }.take(2))
        assertTrue("event: auth-expired" !in lines)
    }
}
