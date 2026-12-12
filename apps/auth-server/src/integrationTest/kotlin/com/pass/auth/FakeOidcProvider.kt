package com.pass.auth

import com.sun.net.httpserver.HttpServer
import java.math.BigInteger
import java.net.InetSocketAddress
import java.net.URLDecoder
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import tools.jackson.databind.json.JsonMapper

/** A test OpenID provider: JWKS + token endpoint issuing RS256 ID tokens, and it checks PKCE like a real one. */
class FakeOidcProvider(private val clientId: String) : AutoCloseable {
    data class Grant(val subject: String, val nonce: String, val challenge: String?, val email: String = "social@example.com")

    private val keys = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    private val mapper = JsonMapper()
    private val encoder = Base64.getUrlEncoder().withoutPadding()
    val grants = ConcurrentHashMap<String, Grant>()
    val pkceChecked = mutableListOf<Boolean>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        executor = Executors.newCachedThreadPool()
        createContext("/jwks") { exchange ->
            val key = keys.public as RSAPublicKey
            val body = mapper.writeValueAsBytes(mapOf("keys" to listOf(mapOf("kty" to "RSA", "kid" to "k1", "use" to "sig", "alg" to "RS256",
                "n" to encoder.encodeToString(unsigned(key.modulus)), "e" to encoder.encodeToString(unsigned(key.publicExponent))))))
            exchange.sendResponseHeaders(200, body.size.toLong()); exchange.responseBody.use { it.write(body) }
        }
        createContext("/token") { exchange ->
            val form = String(exchange.requestBody.readAllBytes()).split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
            }
            val grant = grants.remove(form["code"])
            val verifierOk = grant?.challenge == null || grant.challenge == encoder.encodeToString(
                MessageDigest.getInstance("SHA-256").digest(form["code_verifier"].orEmpty().toByteArray()))
            synchronized(pkceChecked) { pkceChecked += verifierOk }
            val (status, body) = if (grant == null || !verifierOk || form["client_id"] != clientId) 400 to """{"error":"invalid_grant"}"""
            else 200 to mapper.writeValueAsString(mapOf("access_token" to "provider-at", "id_token" to idToken(grant)))
            val bytes = body.toByteArray()
            exchange.responseHeaders.add("Content-Type", "application/json")
            exchange.sendResponseHeaders(status, bytes.size.toLong()); exchange.responseBody.use { it.write(bytes) }
        }
        start()
    }

    val baseUrl: String get() = "http://127.0.0.1:${server.address.port}"

    fun idToken(grant: Grant, issuer: String = baseUrl): String {
        val now = System.currentTimeMillis() / 1000
        val header = encoder.encodeToString(mapper.writeValueAsBytes(mapOf("alg" to "RS256", "kid" to "k1")))
        val claims = encoder.encodeToString(mapper.writeValueAsBytes(mapOf("iss" to issuer, "aud" to clientId, "sub" to grant.subject,
            "nonce" to grant.nonce, "iat" to now, "exp" to now + 300, "email" to grant.email, "email_verified" to true, "nickname" to "소셜사용자")))
        val signature = Signature.getInstance("SHA256withRSA").apply { initSign(keys.private); update("$header.$claims".toByteArray()) }.sign()
        return "$header.$claims.${encoder.encodeToString(signature)}"
    }

    private fun unsigned(value: BigInteger): ByteArray = value.toByteArray().let { if (it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }

    override fun close() = server.stop(0)
}
