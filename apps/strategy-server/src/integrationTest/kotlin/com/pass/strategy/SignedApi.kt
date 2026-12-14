package com.pass.strategy

import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** Signed internal calls, as the gateway or admin-server would make them. */
class SignedApi(private val port: () -> Int, private val secret: ByteArray) {
    private val http = HttpClient.newHttpClient()
    private val mapper = JsonMapper()

    class Answer(val status: Int, val json: JsonNode)

    fun call(method: String, path: String, user: String?, body: Any? = null, caller: String = "gateway",
             headers: Map<String, String> = emptyMap()): Answer {
        val bytes = body?.let { mapper.writeValueAsBytes(it) } ?: ByteArray(0)
        val now = System.currentTimeMillis() / 1000
        val builder = HttpRequest.newBuilder(URI("http://127.0.0.1:${port()}$path"))
            .method(method, if (body == null) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(bytes))
            .header("Content-Type", "application/json")
            .header(InternalHeaders.CALLER, caller).header(InternalHeaders.TIMESTAMP, now.toString())
            .header(InternalHeaders.SIGNATURE, InternalSignature.sign(secret, caller, now, method, path, bytes, user))
        if (user != null) builder.header(InternalHeaders.USER_ID, user)
        headers.forEach { (name, value) -> builder.header(name, value) }
        val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        return Answer(response.statusCode(), mapper.readTree(response.body().ifBlank { "{}" }))
    }
}
