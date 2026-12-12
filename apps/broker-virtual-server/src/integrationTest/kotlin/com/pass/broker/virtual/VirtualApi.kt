package com.pass.broker.virtual

import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** Signed calls to broker-virtual's internal API, as trade-server or account-server would make them. */
class VirtualApi(private val port: () -> Int, private val secret: ByteArray) {
    private val http = HttpClient.newHttpClient()
    private val mapper = JsonMapper()

    class Answer(val status: Int, val json: JsonNode)

    fun call(method: String, path: String, user: String?, body: Any? = null, caller: String = "trade-server"): Answer {
        val bytes = body?.let { mapper.writeValueAsBytes(it) } ?: ByteArray(0)
        val now = System.currentTimeMillis() / 1000
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:${port()}$path"))
            .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(bytes))
            .header("Content-Type", "application/json")
            .header(InternalHeaders.CALLER, caller).header(InternalHeaders.TIMESTAMP, now.toString())
            .header(InternalHeaders.SIGNATURE, InternalSignature.sign(secret, caller, now, method, path, bytes, user))
        if (user != null) builder.header(InternalHeaders.USER_ID, user)
        val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        return Answer(response.statusCode(), mapper.readTree(response.body().ifBlank { "{}" }))
    }

    fun order(orderId: String, accountId: String, side: String, type: String, quantity: String, price: String?,
              environment: String = "kr-virtual", symbol: String = "005930") = linkedMapOf(
        "brokerRequestId" to "$orderId:1", "clientOrderId" to "c-$orderId", "orderId" to orderId, "accountId" to accountId,
        "environment" to environment, "market" to "DOMESTIC", "exchange" to "KRX", "symbol" to symbol, "side" to side,
        "orderType" to type, "quantity" to quantity, "price" to price, "currency" to "KRW",
    )

    /** A coin order (19-d): crypto-virtual, Upbit KRW market. [amount] only for a market buy (C-2). */
    fun coin(orderId: String, accountId: String, side: String, type: String, quantity: String, price: String? = null, amount: String? = null,
             symbol: String = "KRW-BTC") = linkedMapOf(
        "brokerRequestId" to "$orderId:1", "clientOrderId" to "c-$orderId", "orderId" to orderId, "accountId" to accountId,
        "environment" to "crypto-virtual", "market" to "CRYPTO", "exchange" to "UPBIT", "symbol" to symbol, "side" to side,
        "orderType" to type, "quantity" to quantity, "price" to price, "currency" to "KRW", "orderAmount" to amount,
    )
}
