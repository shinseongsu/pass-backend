package com.pass.risk

import com.pass.contracts.ContractExamples
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress

/**
 * instrument-server stand-in for the order-rules call (05 6-7 3번·5번). Answers with the shared contract example
 * (receiving side of the contract, 01 3.5): `999999` is unknown (404), `000270` is halted, every other symbol is listed.
 * The real instrument checks the signature; this one only serves answers.
 */
object FakeInstrument {
    private val example = ContractExamples.internal("instrument-server", "order-rules")
    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/internal/v1/instruments/") { exchange ->
            val symbol = exchange.requestURI.path.split('/').getOrNull(5).orEmpty()
            val (status, body) = when (symbol) {
                "999999" -> 404 to """{"type":"about:blank","title":"Not Found","status":404,"code":"INSTRUMENT_NOT_FOUND"}"""
                "000270" -> 200 to example.replace("\"tradingHalted\": false", "\"tradingHalted\": true")
                else -> 200 to example.replace("005930", symbol)
            }
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", if (status == 200) "application/json" else "application/problem+json")
            exchange.sendResponseHeaders(status, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"
}
