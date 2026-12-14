package com.pass.gateway

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.cloud.gateway.route.RouteLocator
import org.springframework.context.annotation.Import
import org.springframework.http.HttpMethod
import org.springframework.mock.http.server.reactive.MockServerHttpRequest
import org.springframework.mock.web.server.MockServerWebExchange
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import reactor.core.publisher.Mono

/**
 * 사용자 결정 2026-12-14 (02 6.1.0): one gateway program, three entrances. Each test starts the real route table of one
 * profile (application.yaml, -stream, -admin) and checks which paths it serves; nothing is forwarded.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestAuth.Beans::class)
abstract class EntranceTestBase {
    companion object {
        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.env.enabled") { "false" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(ByteArray(32) { 7 }) }
            registry.add("management.server.port") { "0" }
        }
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var routes: RouteLocator
    @Value("\${spring.application.name}") lateinit var caller: String
    private val http = HttpClient.newHttpClient()
    protected val customer get() = "pass_at=${TestAuth.token()}"
    protected val operator get() = "pass_admin_at=${TestAuth.token("op-1", "op-sid", com.pass.support.authtoken.TokenAudience.ADMIN)}"

    protected fun ids(): List<String> = routes.routes.map { it.id }.collectList().block()!!

    /** The route the gateway would pick for this request, or null. */
    protected fun routeOf(method: HttpMethod, path: String): String? {
        val exchange = MockServerWebExchange.from(MockServerHttpRequest.method(method, path))
        return routes.routes.concatMap { r -> Mono.from(r.predicate.apply(exchange)).filter { it }.map { r.id } }.next().block()
    }

    protected fun timeout(id: String): Any? = routes.routes.filter { it.id == id }.next().block()!!.metadata["response-timeout"]

    protected fun status(path: String, method: String = "GET", cookie: String? = null, origin: String? = null): Int {
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .method(method, if (method == "GET") HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString("{}"))
        cookie?.let { builder.header("Cookie", it) }
        origin?.let { builder.header("Origin", it) }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString()).statusCode()
    }
}

class CustomerEntranceTests : EntranceTestBase() {
    @Test
    fun `the customer entrance serves api without streams and never the admin API`() {
        assertEquals("gateway", caller)
        assertEquals(emptyList(), ids().filter { it in setOf("market-stream", "market-streams", "account-stream", "auth-admin", "admin") })
        assertEquals("market", routeOf(HttpMethod.GET, "/api/v1/market/quotes"))
        assertEquals("account-v1", routeOf(HttpMethod.GET, "/api/v1/accounts"))
        // 404 before the login check, with or without a token of either kind.
        assertEquals(404, status("/admin/v1/auth/me"))
        assertEquals(404, status("/admin/v1/kill-switch", cookie = operator))
        assertEquals(404, status("/admin/v1/auth/login", "POST", origin = "http://localhost:3003"))
        assertEquals(404, status("/api/v1/market/stream", cookie = customer))
        assertEquals(404, status("/api/v1/market/streams/s-1/symbols", "PUT", customer, "http://localhost:3000"))
        assertEquals(404, status("/api/v1/accounts/stream?accountId=a", cookie = customer))
        assertEquals(401, status("/api/v1/accounts"))
    }
}

@ActiveProfiles("stream")
class StreamEntranceTests : EntranceTestBase() {
    @Test
    fun `the stream entrance serves only the streams and the stream's symbol list`() {
        assertEquals("gateway-stream", caller)
        assertEquals(listOf("market-stream", "market-streams", "account-stream"), ids())
        assertEquals("market-streams", routeOf(HttpMethod.PUT, "/api/v1/market/streams/s-1/symbols"))
        assertEquals(-1, timeout("market-stream"))
        assertEquals(-1, timeout("account-stream"))
        assertEquals(404, status("/api/v1/accounts", cookie = customer))
        assertEquals(404, status("/api/v1/market/quotes", cookie = customer))
        assertEquals(404, status("/api/v1/auth/login", "POST", origin = "http://localhost:3000"))
        assertEquals(404, status("/admin/v1/auth/me", cookie = operator))
        assertEquals(401, status("/api/v1/market/stream"))
        assertEquals(401, status("/api/v1/market/stream", cookie = operator))
    }
}

@ActiveProfiles("admin")
class AdminEntranceTests : EntranceTestBase() {
    @Test
    fun `the admin entrance serves only the operator API and takes only operator tokens`() {
        assertEquals("gateway-admin", caller)
        assertEquals(listOf("auth-admin", "admin-kis-balance", "admin"), ids())
        assertEquals("auth-admin", routeOf(HttpMethod.POST, "/admin/v1/auth/login"))
        assertEquals("admin-kis-balance", routeOf(HttpMethod.GET, "/admin/v1/brokers/kis/balance"))
        assertEquals("admin", routeOf(HttpMethod.GET, "/admin/v1/kill-switch"))
        assertEquals(30000, timeout("admin-kis-balance"))
        assertEquals(404, status("/api/v1/me", cookie = customer))
        assertEquals(404, status("/api/v1/auth/login", "POST", origin = "http://localhost:3000"))
        assertEquals(404, status("/api/v1/market/stream", cookie = customer))
        assertEquals(401, status("/admin/v1/kill-switch"))
        assertEquals(401, status("/admin/v1/kill-switch", cookie = customer))
        assertEquals(403, status("/admin/v1/auth/login", "POST", origin = "http://localhost:3000"))
    }
}
