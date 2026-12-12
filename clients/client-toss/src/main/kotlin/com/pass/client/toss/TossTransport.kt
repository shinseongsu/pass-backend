package com.pass.client.toss

import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.nio.charset.StandardCharsets
import java.time.Duration
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class TossReply(val status: Int, val body: JsonNode?, val retryAfter: Long?)

fun interface TossTransport {
    /** [form] is sent as `application/x-www-form-urlencoded` (token only); [query] for GET. */
    fun exchange(endpoint: TossEndpoint, headers: Map<String, String>, query: Map<String, String>, form: Map<String, String>?): TossReply
}

/**
 * Spring RestClient transport to `https://openapi.tossinvest.com` (OpenAPI `servers`). Only [TossEndpoint] calls exist,
 * so no order path can be built; a POST other than the token is refused before the network. Own plain RestClient:
 * no internal signatures or trace headers go to Toss. [baseUrl] may point at a fake server in tests.
 */
class RestClientTossTransport(
    private val mapper: JsonMapper,
    private val baseUrl: String = BASE_URL,
    private val rest: RestClient = RestClient.builder().requestFactory(JdkClientHttpRequestFactory(
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()).apply { setReadTimeout(Duration.ofSeconds(5)) }).build(),
) : TossTransport {
    override fun exchange(endpoint: TossEndpoint, headers: Map<String, String>, query: Map<String, String>, form: Map<String, String>?): TossReply {
        require((form != null) == (endpoint == TossEndpoint.TOKEN)) { "only the token request has a body" }
        fun encode(values: Map<String, String>) = values.entries.joinToString("&") {
            URLEncoder.encode(it.key, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8)
        }
        val uri = URI.create(baseUrl.trimEnd('/') + endpoint.path + if (query.isEmpty()) "" else "?" + encode(query))
        val spec = if (form == null) rest.get().uri(uri)
        else rest.post().uri(uri).header("Content-Type", "application/x-www-form-urlencoded").body(encode(form))
        headers.forEach { (key, value) -> spec.header(key, value) }
        return try {
            spec.exchange(RestClient.RequestHeadersSpec.ExchangeFunction { _, response ->
                val text = response.body.readAllBytes().toString(StandardCharsets.UTF_8)
                val json = runCatching { mapper.readTree(text) }.getOrNull()
                TossReply(response.statusCode.value(), json, response.headers.getFirst("Retry-After")?.toLongOrNull())
            })!!
        } catch (_: RestClientException) {
            throw TossFailure(TossErrorKind.UPSTREAM_UNREACHABLE)
        }
    }

    companion object {
        const val BASE_URL = "https://openapi.tossinvest.com"
    }
}
