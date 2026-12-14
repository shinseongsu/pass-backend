package com.pass.gateway

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.util.Base64
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource

/**
 * 보안 점검 2026-12-09: 경로를 인코딩(`%61`)하거나 `;`를 넣어 로그인 확인을 건너뛰지 못해야 한다.
 * 경로 규칙(로그인 필요 여부, 운영자 Origin)은 라우트가 실제로 보는 해석된 경로로 판단한다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(TestAuth.Beans::class)
class GatewayPathBypassTests {
    companion object {
        private val key = ByteArray(32) { 5 }
        val upstream = UpstreamStub(key)

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.env.enabled") { "false" }
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(key) }
            registry.add("management.server.port") { "0" }
            registry.add("pass.gateway.paths.include") { "/**" }
            registry.add("pass.gateway.paths.exclude") { "" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].id") { "account-balance" }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].uri") { upstream.baseUrl }
            registry.add("spring.cloud.gateway.server.webflux.routes[0].predicates[0]") { "Path=/api/account" }
            registry.add("spring.cloud.gateway.server.webflux.routes[1].id") { "auth-admin" }
            registry.add("spring.cloud.gateway.server.webflux.routes[1].uri") { upstream.baseUrl }
            registry.add("spring.cloud.gateway.server.webflux.routes[1].predicates[0]") { "Path=/admin/v1/auth/**" }
        }
    }

    @LocalServerPort var port = 0
    private val http = HttpClient.newHttpClient()

    @BeforeTest fun clear() = synchronized(upstream.seen) { upstream.seen.clear() }

    private fun send(path: String, method: String = "GET", vararg headers: String): HttpResponse<String> {
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .method(method, if (method == "GET") HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofString("{}"))
        headers.toList().chunked(2).forEach { (k, v) -> builder.header(k, v) }
        return http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
    }

    @Test
    fun `encoded or matrix paths still need a customer login`() {
        for (path in listOf("/%61pi/account", "/api;x=1/account", "/%61pi;a/%61ccount")) {
            val response = send(path)
            assertTrue(response.statusCode() in setOf(400, 401, 404), "$path -> ${response.statusCode()}")
        }
        assertTrue(upstream.seen.isEmpty(), "nothing may reach the server without a login")
    }

    @Test
    fun `encoded admin paths still need an operator login and the admin origin`() {
        val response = send("/%61dmin/v1/auth/me")
        assertTrue(response.statusCode() in setOf(400, 401, 404), "-> ${response.statusCode()}")
        val write = send("/%61dmin/v1/auth/logout-x", "POST", "Origin", "http://localhost:3000")
        assertTrue(write.statusCode() in setOf(400, 401, 403, 404), "-> ${write.statusCode()}")
        assertTrue(upstream.seen.isEmpty())
    }

    @Test
    fun `plain paths keep working`() {
        assertEquals(200, send("/api/account", "GET", "Cookie", "pass_at=${TestAuth.token()}").statusCode())
    }
}
