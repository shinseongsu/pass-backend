package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.security.MessageDigest
import java.time.Instant

/** Access tokens live in memory only (서버구성_아키텍처.md 20장), keyed by domain and credentials. */
class KisTokenProvider(private val transport: KisTransport, private val baseUrls: KisBaseUrls, private val log: KisLog) {
    private class Token(val value: String, val expires: Instant)
    private val tokens = mutableMapOf<String, Token>()

    // kis-docs: 접근토큰발급(P) B18:G25.
    @Synchronized
    fun accessToken(env: InvestEnvironment, credentials: KisCredentials): String {
        val hash = MessageDigest.getInstance("SHA-256")
            .digest((baseUrls.forEnvironment(env) + credentials.appKey + credentials.appSecret).toByteArray())
            .joinToString("") { "%02x".format(it) }
        tokens[hash]?.takeIf { it.expires.isAfter(Instant.now().plusSeconds(60)) }?.let { return it.value }
        log.call(env, KisEndpoint.TOKEN, "token.request", "started")
        val node = try {
            transport.exchange(env, KisEndpoint.TOKEN, emptyMap(), emptyMap(), mapOf(
                "grant_type" to "client_credentials", "appkey" to credentials.appKey, "appsecret" to credentials.appSecret,
            )).body
        } catch (failure: KisFailure) {
            log.call(env, KisEndpoint.TOKEN, "token.response", "failed", errorClass = failure.kind.name, brokerCode = failure.brokerCode)
            throw failure
        }
        val token = node.text("access_token")
        val seconds = node.text("expires_in").toLongOrNull()
        if (token.isBlank() || seconds == null || seconds <= 0) {
            log.call(env, KisEndpoint.TOKEN, "token.response", "failed", errorClass = KisErrorKind.AUTHENTICATION_FAILED.name)
            throw KisFailure(KisErrorKind.AUTHENTICATION_FAILED)
        }
        tokens[hash] = Token(token, Instant.now().plusSeconds(seconds))
        log.call(env, KisEndpoint.TOKEN, "token.response", "success")
        return token
    }
}
