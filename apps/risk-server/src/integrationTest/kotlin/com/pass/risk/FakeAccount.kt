package com.pass.risk

import com.pass.contracts.ContractExamples
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * account-server stand-in for `risk-snapshot` (03 6.3), built from the shared contract example (receiving side, 01 3.5).
 * By default every account is healthy: 100,000,000 KRW, nothing held, no loss today. [answer] changes one account's
 * total, day's profit and 005930 value; [down] makes it answer 503.
 */
object FakeAccount {
    private val example = ContractExamples.internal("account-server", "risk-snapshot")
    private val answers = ConcurrentHashMap<String, Triple<String, String, String>>()
    private val down = ConcurrentHashMap.newKeySet<String>()

    fun answer(accountId: String, total: String, dailyPnl: String, held005930: String) { answers[accountId] = Triple(total, dailyPnl, held005930) }

    fun down(accountId: String) { down += accountId }

    private val server: HttpServer = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/internal/v1/accounts/") { exchange ->
            val account = exchange.requestURI.path.split('/')[4]
            val (total, pnl, held) = answers[account] ?: Triple("100000000", "0", "0")
            val body = if (account in down) """{"code":"ACCOUNT_NOT_READY"}""" else example
                .replace("0193a1b2-0000-7000-8000-00000000a001", account).replace("\"2026-12-09T05:10:00Z\"", "\"${Instant.now()}\"")
                .replace("\"totalAssets\": \"10020000\"", "\"totalAssets\": \"$total\"").replace("\"dailyPnl\": \"20000\"", "\"dailyPnl\": \"$pnl\"")
                .replace("\"value\": \"720000\"", "\"value\": \"$held\"")
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(if (account in down) 503 else 200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"
}
