package com.pass.gateway

import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.json.JsonMapper

/** Starts the real gateway against a stub upstream and checks the entrance rules of 02-입구-인증-관리.md 6.1. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestAuth.Beans::class)
class GatewayEndToEndTests {
    companion object {
        val key = ByteArray(32) { 3 }
        val upstream = UpstreamStub(key)
        private val closedPort = ServerSocket(0).use { it.localPort }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.env.enabled") { "false" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(key) }
            registry.add("management.server.port") { "0" }
            // One app serving both /api and /admin/v1 (the shared rules); each entrance's own paths: GatewayProfileRoutingTests.
            registry.add("pass.gateway.paths.include") { "/**" }
            registry.add("pass.gateway.paths.exclude") { "" }
            registry.add("spring.cloud.gateway.server.webflux.globalcors.cors-configurations.[/**].allowed-origins") {
                "http://localhost:3000,http://localhost:3003"
            }
            // A list overridden here replaces the whole list from application.yaml, so each route is complete.
            registry.add("spring.cloud.gateway.server.webflux.routes[0].id") { "account-balance" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].uri") { upstream.baseUrl }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].predicates[0]") { "Path=/api/account" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].metadata.response-timeout") { "700" }
            registry.add("spring.cloud.gateway.server.webflux.routes[1].id") { "down" }
            registry.add("spring.cloud.gateway.server.webflux.routes[1].uri") { "http://127.0.0.1:$closedPort" }
            registry.add("spring.cloud.gateway.server.webflux.routes[1].predicates[0]") { "Path=/api/down" }
            registry.add("spring.cloud.gateway.server.webflux.routes[2].id") { "auth-api" }
            registry.add("spring.cloud.gateway.server.webflux.routes[2].uri") { upstream.baseUrl }
            registry.add("spring.cloud.gateway.server.webflux.routes[2].predicates[0]") { "Path=/api/v1/auth/**" }
            registry.add("spring.cloud.gateway.server.webflux.routes[3].id") { "auth-admin" }
            registry.add("spring.cloud.gateway.server.webflux.routes[3].uri") { upstream.baseUrl }
            registry.add("spring.cloud.gateway.server.webflux.routes[3].predicates[0]") { "Path=/admin/v1/auth/**" }
            registry.add("spring.cloud.gateway.server.webflux.routes[4].id") { "admin" }
            registry.add("spring.cloud.gateway.server.webflux.routes[4].uri") { upstream.baseUrl }
            registry.add("spring.cloud.gateway.server.webflux.routes[4].predicates[0]") { "Path=/admin/v1/**" }
        }
    }

    @LocalServerPort var port = 0
    private val http = HttpClient.newHttpClient()
    private val mapper = JsonMapper()

    @BeforeTest fun clear() {
        synchronized(upstream.seen) { upstream.seen.clear() }
        TestAuth.redisDown = false
    }

    private val login = "pass_at=${TestAuth.token()}"
    @AfterTest fun noop() = Unit

    private fun send(path: String, method: String = "GET", body: String = "", vararg headers: String): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path")).method(method,
            if (body.isEmpty()) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString(body))
        headers.toList().chunked(2).forEach { (k, v) -> builder.header(k, v) }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    private fun error(response: HttpResponse<String>, status: Int, code: String) {
        assertEquals(status, response.statusCode(), response.body())
        val json = mapper.readTree(response.body())
        assertEquals(code, json.get("code").asString())
        assertEquals(response.headers().firstValue("X-Trace-Id").orElse(null), json.get("traceId").asString())
        assertEquals(json.get("traceId").asString(), json.get("requestId").asString())
    }

    @Test
    fun `forged headers are dropped, a fresh trace starts and the forward is signed without cookies`() {
        val forgedTrace = "4bf92f3577b34da6a3ce929d0e0e4736"
        val response = send("/api/account?environment=kr-demo&note=a%20b", "GET", "",
            "traceparent", "00-$forgedTrace-00f067aa0ba902b7-01", "X-Trace-Id", "forged", "X-Pass-User-Id", "victim",
            "X-Pass-Caller", "trade-server", "Cookie", login)
        assertEquals(200, response.statusCode())
        val seen = upstream.seen.single()
        assertTrue(seen.signatureValid)
        assertEquals("gateway", seen.headers[UpstreamStub.CALLER_HEADER])
        assertEquals("/api/account?environment=kr-demo&note=a%20b", seen.pathAndQuery)
        // The user comes from the checked token, never from the browser's header, and is covered by the signature.
        assertEquals("user-1", seen.headers["x-pass-user-id"])
        assertNull(seen.headers["cookie"])
        val forwardedTrace = seen.headers.getValue("traceparent").split("-")[1]
        assertNotEquals(forgedTrace, forwardedTrace)
        assertEquals(forwardedTrace, response.headers().firstValue("X-Trace-Id").orElse(null))
    }

    @Test
    fun `every request leaves one access line with the trace and never the query string`() {
        val logger = org.slf4j.LoggerFactory.getLogger("gateway.access") as ch.qos.logback.classic.Logger
        val appender = ch.qos.logback.core.read.ListAppender<ch.qos.logback.classic.spi.ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            val ok = send("/api/account?environment=kr-demo", "GET", "", "Cookie", login)
            error(send("/api/account", "POST", "x"), 403, "ORIGIN_REJECTED")
            Thread.sleep(200)
            // What the JSON log line will contain: MDC entries plus the structured fields (never both for one key).
            val lines = appender.list.map { e ->
                val fields = e.keyValuePairs.associate { it.key to it.value.toString() }
                assertTrue(fields.keys.none { it in e.mdcPropertyMap.keys }, "duplicate key would drop the line")
                e.mdcPropertyMap + fields
            }
            val first = lines.first { it["httpStatus"] == "200" }
            assertEquals(ok.headers().firstValue("X-Trace-Id").get(), first["traceId"])
            assertEquals("/api/account", first["target"])
            assertEquals("account-balance", first["route"])
            assertEquals("ORIGIN_REJECTED", lines.first { it["httpStatus"] == "403" }["errorClass"])
            assertFalse(appender.list.any { it.keyValuePairs.toString().contains("kr-demo") })
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `unknown, internal and actuator paths are 404 with the shared error body`() {
        for (path in listOf("/nope", "/internal/v1/broker/accounts", "/actuator/health")) error(send(path), 404, "NOT_FOUND")
        // Under /api the login comes first, so a stranger cannot even list which paths exist.
        error(send("/api/v1/accounts"), 401, "UNAUTHENTICATED")
        error(send("/api/v1/accounts", "GET", "", "Cookie", login), 404, "NOT_FOUND")
        assertTrue(upstream.seen.isEmpty())
    }

    @Test
    fun `writes need one of our screens as Origin, and the body reaches upstream signed`() {
        error(send("/api/account", "POST", """{"a":1}""", "Content-Type", "application/json"), 403, "ORIGIN_REJECTED")
        error(send("/api/account", "POST", """{"a":1}""", "Origin", "https://evil.example"), 403, "ORIGIN_REJECTED")
        assertTrue(upstream.seen.isEmpty())
        val ok = send("/api/account", "POST", """{"a":1}""", "Origin", "http://localhost:3000", "Content-Type", "application/json", "Cookie", login)
        assertEquals(200, ok.statusCode())
        val seen = upstream.seen.single()
        assertEquals("""{"a":1}""", seen.body)
        assertTrue(seen.signatureValid)
    }

    @Test
    fun `slow and unreachable servers become 504 and 502 without exception text`() {
        val slow = send("/api/account?slow=1", "GET", "", "Cookie", login)
        error(slow, 504, "GATEWAY_TIMEOUT")
        val down = send("/api/down", "GET", "", "Cookie", login)
        error(down, 502, "UPSTREAM_UNAVAILABLE")
        assertFalse(down.body().contains("Exception"))
        assertNotNull(down.headers().firstValue("X-Trace-Id").orElse(null))
    }

    @Test
    fun `api paths need a live customer login and say why they refuse`() {
        error(send("/api/account"), 401, "UNAUTHENTICATED")
        error(send("/api/account", "GET", "", "Cookie", "pass_at=garbage"), 401, "UNAUTHENTICATED")
        error(send("/api/account", "GET", "", "Cookie", "pass_at=${TestAuth.token(lifetimeSeconds = -1, sessionId = "old")}"), 401, "TOKEN_EXPIRED")
        error(send("/api/account", "GET", "", "Cookie", "pass_at=${TestAuth.token(keyId = "unknown")}"), 401, "UNAUTHENTICATED")
        val revoked = TestAuth.token(sessionId = "revoked").also { TestAuth.sessions["revoked"] = com.pass.gateway.application.SessionState.REVOKED }
        error(send("/api/account", "GET", "", "Cookie", "pass_at=$revoked"), 401, "SESSION_REVOKED")
        val gone = TestAuth.token(sessionId = "gone").also { TestAuth.sessions.remove("gone") }
        error(send("/api/account", "GET", "", "Cookie", "pass_at=$gone"), 401, "SESSION_EXPIRED")
        // A customer token is never an operator token, and the other way round (09 16장).
        error(send("/admin/v1/anything", "GET", "", "Cookie", login), 401, "UNAUTHENTICATED")
        val operator = TestAuth.token(audience = com.pass.support.authtoken.TokenAudience.ADMIN, sessionId = "op")
        error(send("/api/account", "GET", "", "Cookie", "pass_at=$operator"), 401, "UNAUTHENTICATED")
        assertTrue(upstream.seen.isEmpty())
    }

    @Test
    fun `when Redis cannot be read, reads continue on the signature and writes are refused`() {
        TestAuth.redisDown = true
        assertEquals(200, send("/api/account", "GET", "", "Cookie", login).statusCode())
        error(send("/api/account", "POST", "{}", "Origin", "http://localhost:3000", "Cookie", login), 503, "AUTH_UNAVAILABLE")
    }

    @Test
    fun `login calls reach auth-server with the cookies and the browser IP, never a forged one`() {
        val response = send("/api/v1/auth/login", "POST", """{"email":"a@b.cd"}""", "Origin", "http://localhost:3000",
            "Cookie", "pass_did=device-key", "X-Pass-Client-Ip", "6.6.6.6", "Content-Type", "application/json")
        assertEquals(200, response.statusCode())
        val seen = upstream.seen.single()
        assertEquals("pass_did=device-key", seen.headers["cookie"])
        assertEquals("127.0.0.1", seen.headers["x-pass-client-ip"])
        assertNull(seen.headers["x-pass-user-id"])
        assertTrue(seen.signatureValid)
        error(send("/api/v1/auth/session"), 401, "UNAUTHENTICATED")
    }

    @Test
    fun `operator login is open only from the admin screen, and me needs an operator token`() {
        error(send("/admin/v1/auth/login", "POST", "{}", "Origin", "http://localhost:3000"), 403, "ORIGIN_REJECTED")
        assertEquals(200, send("/admin/v1/auth/login", "POST", "{}", "Origin", "http://localhost:3003", "Cookie", "pass_admin_at=x").statusCode())
        assertEquals("pass_admin_at=x", upstream.seen.single().headers["cookie"])
        error(send("/admin/v1/auth/me", "GET", "", "Cookie", login), 401, "UNAUTHENTICATED")
        val operator = TestAuth.token(userId = "op-1", sessionId = "op-sid", audience = com.pass.support.authtoken.TokenAudience.ADMIN)
        val me = send("/admin/v1/auth/me", "GET", "", "Cookie", "pass_admin_at=$operator")
        assertEquals(200, me.statusCode())
        assertEquals("op-1", upstream.seen.last().headers["x-pass-user-id"])
    }

    @Test
    fun `operator and customer login cookies never reach the other login (three entrances share localhost cookies)`() {
        send("/admin/v1/auth/login", "POST", "{}", "Origin", "http://localhost:3003", "Cookie", "pass_at=u; pass_rt=r; pass_admin_at=a")
        assertEquals("pass_admin_at=a", upstream.seen.last().headers["cookie"])
        send("/api/v1/auth/login", "POST", "{}", "Origin", "http://localhost:3000", "Cookie", "pass_did=d; pass_admin_at=a")
        assertEquals("pass_did=d", upstream.seen.last().headers["cookie"])
        send("/admin/v1/auth/logout", "POST", "{}", "Origin", "http://localhost:3003", "Cookie", "pass_at=u")
        assertNull(upstream.seen.last().headers["cookie"])
    }

    @Test
    fun `admin API takes only operator tokens and gets a masked IP but never the cookie`() {
        val operator = TestAuth.token(userId = "op-1", sessionId = "op-sid", audience = com.pass.support.authtoken.TokenAudience.ADMIN)
        error(send("/admin/v1/kill-switch", "GET", "", "Cookie", login), 401, "UNAUTHENTICATED")
        error(send("/admin/v1/kill-switch/on", "POST", "{}", "Origin", "http://localhost:3000", "Cookie", "pass_admin_at=$operator"),
            403, "ORIGIN_REJECTED")
        val ok = send("/admin/v1/kill-switch/on", "POST", "{\"reason\":\"x\"}", "Origin", "http://localhost:3003",
            "Cookie", "pass_admin_at=$operator", "X-Pass-Client-Ip-Masked", "1.2.3.x")
        assertEquals(200, ok.statusCode())
        val seen = upstream.seen.last()
        assertTrue(seen.signatureValid)
        assertEquals("op-1", seen.headers["x-pass-user-id"])
        assertEquals("127.0.0.x", seen.headers["x-pass-client-ip-masked"])
        assertNull(seen.headers["cookie"])
        assertNull(seen.headers["x-pass-client-ip"])
    }
}
