package com.pass.auth

import com.pass.support.internalapi.InternalHeaders
import com.pass.support.internalapi.InternalSignature
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse

/** Sends requests the way the gateway does: signed, with the client IP header, and a small cookie jar. */
class SignedClient(private val port: Int, private val key: ByteArray, private val caller: String = "gateway") {
    private val http = HttpClient.newHttpClient()
    val cookies = mutableMapOf<String, String>()
    /** The signed `X-Pass-User-Id` (server-to-server calls made for a user); null for the gateway's login paths. */
    var user: String? = null

    fun get(path: String, signed: Boolean = true) = send("GET", path, "", signed)

    fun post(path: String, json: String = "", signed: Boolean = true) = send("POST", path, json, signed)

    fun delete(path: String, json: String = "") = send("DELETE", path, json, true)

    private fun send(method: String, path: String, json: String, signed: Boolean): HttpResponse<String> {
        val body = json.toByteArray()
        val builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .method(method, if (body.isEmpty()) HttpRequest.BodyPublishers.noBody() else HttpRequest.BodyPublishers.ofByteArray(body))
            .header("Content-Type", "application/json")
            .header("User-Agent", "Mozilla/5.0 (Macintosh; Mac OS X) Chrome/140")
            .header("X-Pass-Client-Ip", "203.0.113.7")
        if (cookies.isNotEmpty()) builder.header("Cookie", cookies.entries.joinToString("; ") { "${it.key}=${it.value}" })
        if (signed) {
            val now = System.currentTimeMillis() / 1000
            builder.header(InternalHeaders.CALLER, caller).header(InternalHeaders.TIMESTAMP, now.toString())
                .header(InternalHeaders.SIGNATURE, InternalSignature.sign(key, caller, now, method, path, body, user))
            user?.let { builder.header(InternalHeaders.USER_ID, it) }
        }
        val response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString())
        response.headers().allValues("set-cookie").forEach { header ->
            val (name, value) = header.substringBefore(';').split('=', limit = 2)
            if (value.isEmpty() || header.contains("Max-Age=0")) cookies.remove(name) else cookies[name] = value
        }
        return response
    }
}
