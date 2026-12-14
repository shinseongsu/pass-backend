package com.pass.gateway

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "management.server.port=0", "pass.gateway.rate-limit.anon-per-minute=2",
    // Paths an entrance does not serve are 404 before the limit; this test counts anonymous calls on any path.
    "pass.gateway.paths.include=/**", "pass.gateway.paths.exclude=",
    "pass.gateway.rate-limit.order-per-minute=2", "pass.gateway.rate-limit.write-per-minute=100",
    "pass.internal-api.secret=dGVzdC1vbmx5LWludGVybmFsLWtleS0zMi1ieXRlcyE=",
])
@Import(TestAuth.Beans::class)
class GatewayRateLimitTests {
    @LocalServerPort var port = 0

    @Test
    fun `requests over the per-IP limit get 429 with Retry-After`() {
        val http = HttpClient.newHttpClient()
        fun call() = http.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/nope")).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(404, call().statusCode())
        assertEquals(404, call().statusCode())
        val limited = call()
        assertEquals(429, limited.statusCode())
        assertTrue(limited.body().contains("\"RATE_LIMITED\""))
        assertTrue(limited.headers().firstValue("Retry-After").get().toInt() in 1..60)
    }

    @Test
    fun `orders have their own smaller per-user bucket (02 5_1 order)`() {
        val http = HttpClient.newHttpClient()
        val login = "pass_at=${TestAuth.token(userId = "order-user")}"
        fun order() = http.send(HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/v1/orders"))
            .POST(HttpRequest.BodyPublishers.ofString("{}")).header("Content-Type", "application/json")
            .header("Origin", "http://localhost:3000").header("Cookie", login).build(), HttpResponse.BodyHandlers.ofString())
        // No trade-server in this test: the first two reach the route (502), the third is stopped at the entrance.
        assertTrue(order().statusCode() != 429)
        assertTrue(order().statusCode() != 429)
        assertEquals(429, order().statusCode())
    }
}
