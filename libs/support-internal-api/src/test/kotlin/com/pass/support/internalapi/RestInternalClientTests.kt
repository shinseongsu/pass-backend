package com.pass.support.internalapi

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.time.Duration
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule

class RestInternalClientTests {
    private val key = ByteArray(32) { 7 }
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()
    private val hits = AtomicInteger()
    private var server: HttpServer? = null

    @AfterTest fun stop() { server?.stop(0) }

    private fun serve(status: Int, body: String = "", delayMs: Long = 0): URI {
        val http = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        http.createContext("/") { exchange ->
            hits.incrementAndGet()
            val uri = exchange.requestURI
            val pathAndQuery = uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
            val headers = exchange.requestHeaders
            val expected = InternalSignature.sign(key, headers.getFirst(InternalHeaders.CALLER), headers.getFirst(InternalHeaders.TIMESTAMP).toLong(),
                exchange.requestMethod, pathAndQuery, exchange.requestBody.readAllBytes(), null)
            Thread.sleep(delayMs)
            val code = if (expected == headers.getFirst(InternalHeaders.SIGNATURE)) status else 401
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", if (code >= 400) "application/problem+json" else "application/json")
            exchange.sendResponseHeaders(code, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            if (bytes.isNotEmpty()) exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        http.executor = java.util.concurrent.Executors.newCachedThreadPool()
        http.start()
        server = http
        return URI("http://127.0.0.1:${http.address.port}")
    }

    private fun client(base: URI, retries: Int = 2, readMs: Long = 2_000): InternalClient {
        val target = InternalApiProperties.Target(base, Duration.ofMillis(300), Duration.ofMillis(readMs), retries)
        val properties = InternalApiProperties(targets = mapOf("broker-kis-server" to target))
        return InternalClients(RestClient.builder(), properties, InternalSecret(key), "account-server", mapper).forTarget("broker-kis-server")
    }

    data class Pong(val value: String)

    @Test
    fun `signed GET with a query reaches the server and parses the body`() {
        val pong = client(serve(200, """{"value":"ok"}""")).get<Pong>("/internal/v1/broker/accounts", mapOf("environment" to "kr-demo", "skip" to null))
        assertEquals("ok", pong.value)
    }

    @Test
    fun `error answers carry the problem body and are not retried`() {
        val problem = """{"title":"Bad Gateway","status":502,"code":"BROKER_REJECTED","detail":"x","brokerCode":"APBK0000"}"""
        val failure = assertThrows<InternalCallFailure> { client(serve(502, problem)).get<Pong>("/internal/v1/x") }
        assertEquals(InternalFailureKind.FAILED, failure.kind)
        assertEquals("BROKER_REJECTED", failure.problem?.code)
        assertEquals(1, hits.get())
        assertEquals(InternalFailureKind.RATE_LIMITED, assertThrows<InternalCallFailure> { client(serve(429)).get<Pong>("/internal/v1/x") }.kind)
        server?.stop(0)
        assertEquals(InternalFailureKind.REJECTED, assertThrows<InternalCallFailure> { client(serve(404)).get<Pong>("/internal/v1/x") }.kind)
    }

    @Test
    fun `refused connections are NOT_SENT and late answers are UNKNOWN`() {
        val closed = ServerSocket(0).use { it.localPort }
        assertEquals(InternalFailureKind.NOT_SENT,
            assertThrows<InternalCallFailure> { client(URI("http://127.0.0.1:$closed"), retries = 0).get<Pong>("/internal/v1/x") }.kind)
        val slow = serve(200, """{"value":"late"}""", delayMs = 800)
        assertEquals(InternalFailureKind.UNKNOWN, assertThrows<InternalCallFailure> { client(slow, retries = 1, readMs = 200).get<Pong>("/internal/v1/x") }.kind)
        assertEquals(2, hits.get(), "GET is retried once")
    }

    @Test
    fun `POST is never retried`() {
        val slow = serve(200, """{"value":"late"}""", delayMs = 800)
        assertThrows<InternalCallFailure> { client(slow, retries = 2, readMs = 200).post<Pong>("/internal/v1/x", mapOf("a" to "b")) }
        Thread.sleep(900)
        assertEquals(1, hits.get())
    }
}
