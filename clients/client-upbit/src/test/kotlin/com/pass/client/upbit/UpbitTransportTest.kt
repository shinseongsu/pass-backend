package com.pass.client.upbit

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import tools.jackson.databind.json.JsonMapper

/** The real RestClient transport against a throwaway server on 127.0.0.1 (never Upbit). */
class UpbitTransportTest {
    private val seen = mutableListOf<Pair<String, Map<String, List<String>>>>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/") { exchange ->
            seen += exchange.requestURI.toString() to exchange.requestHeaders.toMap()
            val body = """[{"market":"KRW-BTC","trade_volume":0.00000001}]""".toByteArray()
            exchange.responseHeaders.add("Remaining-Req", "group=ticker; min=600; sec=9")
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        start()
    }

    @AfterTest
    fun stop() = server.stop(0)

    @Test
    fun `GET with the query, no Origin header, exact numbers and the Remaining-Req header`() {
        val reply = RestClientUpbitTransport(JsonMapper.builder().build(), "http://127.0.0.1:${server.address.port}")
            .get(UpbitEndpoint.TICKER, mapOf("markets" to "KRW-BTC"))
        assertEquals("/v1/ticker?markets=KRW-BTC", seen.single().first)
        assertNull(seen.single().second.keys.firstOrNull { it.equals("Origin", ignoreCase = true) })
        assertEquals("group=ticker; min=600; sec=9", reply.remainingReq)
        assertEquals("0.00000001", reply.body!!.get(0).get("trade_volume").decimalValue().toPlainString())
    }
}
