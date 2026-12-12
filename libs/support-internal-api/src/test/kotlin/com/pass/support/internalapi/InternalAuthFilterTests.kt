package com.pass.support.internalapi

import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import tools.jackson.databind.json.JsonMapper

class InternalAuthFilterTests {
    @RestController
    class Probe {
        @GetMapping("/internal/v1/broker/accounts") fun accounts() = "ok"
        @PostMapping("/internal/v1/broker/orders") fun order(@RequestBody body: String) = body
        @GetMapping("/internal/v1/unlisted") fun unlisted() = "ok"
    }

    private val key = ByteArray(32) { it.toByte() }
    private val now = 1_800_000_000L
    private val properties = InternalApiProperties(allowedCallers = listOf(
        InternalApiProperties.CallerRule("/internal/v1/broker/accounts/**", listOf("account-server")),
        InternalApiProperties.CallerRule("/internal/v1/broker/orders/**", listOf("trade-server")),
    ))
    private val filter = InternalAuthFilter(InternalSecret(key), properties, JsonMapper(), null,
        Clock.fixed(Instant.ofEpochSecond(now), ZoneOffset.UTC))
    private val mvc = MockMvcBuilders.standaloneSetup(Probe()).addFilter<StandaloneMockMvcBuilder>(filter).build()

    private fun MockHttpServletRequestBuilder.signed(caller: String, method: String, path: String, body: String = "", ts: Long = now, sig: String? = null) =
        header(InternalHeaders.CALLER, caller).header(InternalHeaders.TIMESTAMP, ts.toString())
            .header(InternalHeaders.SIGNATURE, sig ?: InternalSignature.sign(key, caller, ts, method, path, body.toByteArray(), null))

    @Test
    fun `a correctly signed allowed caller passes and the body is still readable`() {
        assertEquals(200, mvc.perform(get("/internal/v1/broker/accounts").signed("account-server", "GET", "/internal/v1/broker/accounts")).andReturn().response.status)
        val response = mvc.perform(post("/internal/v1/broker/orders").contentType(MediaType.TEXT_PLAIN).content("hello")
            .signed("trade-server", "POST", "/internal/v1/broker/orders", "hello")).andReturn().response
        assertEquals(200, response.status)
        assertEquals("hello", response.contentAsString)
    }

    @Test
    fun `missing headers, old timestamps and bad signatures get 401 without leaking the signature`() {
        val path = "/internal/v1/broker/accounts"
        assertEquals(401, mvc.perform(get(path)).andReturn().response.status)
        assertEquals(401, mvc.perform(get(path).signed("account-server", "GET", path, ts = now - 31)).andReturn().response.status)
        val bad = mvc.perform(get(path).signed("account-server", "GET", path, sig = "forged-signature")).andReturn().response
        assertEquals(401, bad.status)
        assertEquals("application/problem+json", bad.contentType)
        assertFalse(bad.contentAsString.contains("forged-signature"))
        // Signed for a different query than the one sent.
        assertEquals(401, mvc.perform(get("$path?environment=kr-demo").signed("account-server", "GET", path)).andReturn().response.status)
    }

    @Test
    fun `callers outside the allow-list and unlisted paths get 403`() {
        val orders = "/internal/v1/broker/orders"
        assertEquals(403, mvc.perform(post(orders).content("x").signed("strategy-server", "POST", orders, "x")).andReturn().response.status)
        assertEquals(403, mvc.perform(get("/internal/v1/unlisted").signed("account-server", "GET", "/internal/v1/unlisted")).andReturn().response.status)
    }
}

class ProtectedPrefixTests {
    @Test
    fun `extra prefixes such as api are guarded, other paths are not`() {
        val properties = InternalApiProperties(protectedPathPrefixes = listOf("/internal/", "/api/"),
            allowedCallers = listOf(InternalApiProperties.CallerRule("/api/**", listOf("gateway"))))
        val filter = InternalAuthFilter(InternalSecret(ByteArray(32)), properties, JsonMapper(), null)
        val mvc = MockMvcBuilders.standaloneSetup(ApiProbe()).addFilter<StandaloneMockMvcBuilder>(filter).build()
        assertEquals(401, mvc.perform(get("/api/account")).andReturn().response.status)
        assertEquals(200, mvc.perform(get("/public")).andReturn().response.status)
    }

    @RestController
    class ApiProbe {
        @GetMapping("/api/account") fun account() = "ok"
        @GetMapping("/public") fun public() = "ok"
    }
}
