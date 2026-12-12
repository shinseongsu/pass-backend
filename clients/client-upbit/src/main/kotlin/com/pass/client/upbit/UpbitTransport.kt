package com.pass.client.upbit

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

/** [remainingReq]: the `Remaining-Req` header as sent (`group=ticker; min=600; sec=9`). */
class UpbitReply(val status: Int, val body: JsonNode?, val remainingReq: String?)

fun interface UpbitTransport {
    fun get(endpoint: UpbitEndpoint, query: Map<String, String>): UpbitReply
}

/**
 * Spring RestClient transport to `https://api.upbit.com` (rest-api-guide "Endpoint"). GET only, and only [UpbitEndpoint]
 * paths, so no order or withdrawal can be built. Own plain RestClient: no internal signatures, trace headers or `Origin`
 * go to Upbit (an `Origin` header drops the limit to one call per 10 s, rate-limits 17줄). Numbers are read as exact
 * decimals: Upbit sends prices and sizes as JSON numbers, and a double would lose coin quantities.
 */
class RestClientUpbitTransport(
    mapper: JsonMapper,
    private val baseUrl: String = BASE_URL,
    private val rest: RestClient = RestClient.builder().requestFactory(JdkClientHttpRequestFactory(
        HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build()).apply { setReadTimeout(Duration.ofSeconds(3)) }).build(),
) : UpbitTransport {
    private val log = LoggerFactory.getLogger("client.upbit")
    private val reader = mapper.readerFor(JsonNode::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)

    override fun get(endpoint: UpbitEndpoint, query: Map<String, String>): UpbitReply {
        val text = query.entries.joinToString("&") { URLEncoder.encode(it.key, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8) }
        val uri = URI.create(baseUrl.trimEnd('/') + endpoint.path + if (text.isEmpty()) "" else "?$text")
        val started = System.nanoTime()
        val reply = try {
            rest.get().uri(uri).header("Accept", "application/json").exchange(RestClient.RequestHeadersSpec.ExchangeFunction { _, response ->
                val body = response.body.readAllBytes().toString(StandardCharsets.UTF_8)
                UpbitReply(response.statusCode.value(), runCatching { reader.readValue<JsonNode>(body) }.getOrNull(), response.headers.getFirst("Remaining-Req"))
            })!!
        } catch (_: RestClientException) {
            log.atWarn().field("event", "upbit.request.failed").field("result", "failed").field("apiId", endpoint.operationId)
                .field("errorClass", "UPSTREAM_UNREACHABLE").field("durationMs", (System.nanoTime() - started) / 1_000_000).log("upbit.request.failed")
            throw UpbitFailure(UpbitErrorKind.UPSTREAM_UNREACHABLE)
        }
        val event = if (reply.status == 200) log.atInfo() else log.atWarn()
        event.field("event", "upbit.request.complete").field("result", if (reply.status == 200) "success" else "failed")
            .field("apiId", endpoint.operationId).field("target", query["markets"]).field("status", reply.status).field("remainingReq", reply.remainingReq)
            .field("durationMs", (System.nanoTime() - started) / 1_000_000).log("upbit.request.complete")
        return reply
    }

    companion object {
        const val BASE_URL = "https://api.upbit.com"
    }
}
