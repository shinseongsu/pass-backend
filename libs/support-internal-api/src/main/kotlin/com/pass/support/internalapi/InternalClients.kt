package com.pass.support.internalapi

import java.net.http.HttpClient
import java.time.Clock
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.MDC
import org.springframework.http.client.ClientHttpRequestInterceptor
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/**
 * One client (and connection pool) per target server, so a slow server cannot starve calls to the others.
 * The Boot-provided RestClient.Builder carries Micrometer observation, which adds the W3C `traceparent` header.
 */
class InternalClients(
    private val builder: RestClient.Builder,
    private val properties: InternalApiProperties,
    private val secret: InternalSecret,
    private val caller: String,
    private val mapper: JsonMapper,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val clients = ConcurrentHashMap<String, InternalClient>()

    fun forTarget(target: String): InternalClient = clients.computeIfAbsent(target) { name ->
        val settings = properties.targets[name] ?: error("pass.internal-api.targets.$name is not configured")
        val http = HttpClient.newBuilder().connectTimeout(settings.connectTimeout).build()
        val factory = JdkClientHttpRequestFactory(http).apply { setReadTimeout(settings.readTimeout) }
        val rest = builder.clone().baseUrl(settings.baseUrl.toString()).requestFactory(factory).requestInterceptor(signer()).build()
        RestInternalClient(name, rest, settings.getRetries, mapper)
    }

    private fun signer() = ClientHttpRequestInterceptor { request, body, execution ->
        val timestamp = clock.instant().epochSecond
        val uri = request.uri
        val pathAndQuery = uri.rawPath + (uri.rawQuery?.let { "?$it" } ?: "")
        // The gateway puts the checked user ID in MDC (stage 3); it is passed on and signed with the request.
        val userId = MDC.get(USER_ID_MDC_KEY)
        request.headers.set(InternalHeaders.CALLER, caller)
        request.headers.set(InternalHeaders.TIMESTAMP, timestamp.toString())
        if (userId != null) request.headers.set(InternalHeaders.USER_ID, userId)
        request.headers.set(InternalHeaders.SIGNATURE,
            InternalSignature.sign(secret.key, caller, timestamp, request.method.name(), pathAndQuery, body, userId))
        execution.execute(request, body)
    }

    companion object {
        const val USER_ID_MDC_KEY = "userId"
    }
}
