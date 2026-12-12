package com.pass.client.bithumb

import com.pass.support.logging.field
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.nio.charset.StandardCharsets
import java.time.Duration
import org.slf4j.LoggerFactory
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class BithumbReply(val status: Int, val body: JsonNode?)

fun interface BithumbTransport {
    fun get(endpoint: BithumbEndpoint, query: Map<String, String>): BithumbReply
}

/**
 * Spring RestClient transport to `https://api.bithumb.com` (OpenAPI `servers`: `https://api.bithumb.com/v1`). GET only,
 * and only [BithumbEndpoint] paths, so no order or withdrawal can be built. Own plain RestClient: no internal signatures
 * or trace headers go to Bithumb. Numbers are read as exact decimals (prices and sizes are JSON numbers).
 */
class RestClientBithumbTransport(
    mapper: JsonMapper,
    private val baseUrl: String = BASE_URL,
    private val rest: RestClient = RestClient.builder().requestFactory(JdkClientHttpRequestFactory(
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()).apply { setReadTimeout(Duration.ofSeconds(3)) }).build(),
) : BithumbTransport {
    private val log = LoggerFactory.getLogger("client.bithumb")
    private val reader = mapper.readerFor(JsonNode::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    override fun get(endpoint: BithumbEndpoint, query: Map<String, String>): BithumbReply {
        val text = query.entries.joinToString("&") { URLEncoder.encode(it.key, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8) }
        val uri = URI.create(baseUrl.trimEnd('/') + endpoint.path + if (text.isEmpty()) "" else "?$text")
        val started = System.nanoTime()
        val reply = try {
            rest.get().uri(uri).header("Accept", "application/json").exchange(RestClient.RequestHeadersSpec.ExchangeFunction { _, response ->
                val body = response.body.readAllBytes().toString(StandardCharsets.UTF_8)
                BithumbReply(response.statusCode.value(), runCatching { reader.readValue<JsonNode>(body) }.getOrNull())
            })!!
        } catch (_: RestClientException) {
            log.atWarn().field("event", "bithumb.request.failed").field("result", "failed").field("apiId", endpoint.operationId)
                .field("errorClass", "UPSTREAM_UNREACHABLE").field("durationMs", (System.nanoTime() - started) / 1_000_000).log("bithumb.request.failed")
            throw BithumbFailure(BithumbErrorKind.UPSTREAM_UNREACHABLE)
        }
        val ok = reply.status == 200 && reply.body?.isArray == true
        (if (ok) log.atInfo() else log.atWarn()).field("event", "bithumb.request.complete").field("result", if (ok) "success" else "failed")
            .field("apiId", endpoint.operationId).field("target", query["markets"]).field("status", reply.status)
            .field("durationMs", (System.nanoTime() - started) / 1_000_000).log("bithumb.request.complete")
        return reply
    }

    companion object {
        const val BASE_URL = "https://api.bithumb.com"
    }
}
