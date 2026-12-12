package com.pass.gateway

import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.Executors

/** A tiny upstream server that records what the gateway forwarded and checks the internal signature. */
class UpstreamStub(private val key: ByteArray) : AutoCloseable {
    class Seen(val method: String, val pathAndQuery: String, val headers: Map<String, String>, val body: String, val signatureValid: Boolean)

    val seen = mutableListOf<Seen>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/") { exchange ->
            val uri = exchange.requestURI
            val pathAndQuery = uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
            val headers = exchange.requestHeaders.mapKeys { it.key.lowercase() }.mapValues { it.value.joinToString(",") }
            val body = exchange.requestBody.readAllBytes()
            val expected = runCatching {
                InternalSignature.sign(key, headers.getValue("x-pass-caller"), headers.getValue("x-pass-timestamp").toLong(),
                    exchange.requestMethod, pathAndQuery, body, headers["x-pass-user-id"])
            }.getOrNull()
            synchronized(seen) { seen += Seen(exchange.requestMethod, pathAndQuery, headers, String(body), expected == headers["x-pass-signature"]) }
            if (uri.rawQuery?.contains("slow=1") == true) Thread.sleep(1_500)
            val reply = """{"ok":true}""".toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, reply.size.toLong())
            exchange.responseBody.use { it.write(reply) }
        }
        start()
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"

    override fun close() = server.stop(0)

    companion object {
        val CALLER_HEADER = InternalHeaders.CALLER.lowercase()
    }
}
