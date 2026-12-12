package com.pass.client.kis

import com.pass.core.InvestEnvironment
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

class KisReply(val body: JsonNode, val continuation: String)

interface KisTransport {
    fun exchange(environment: InvestEnvironment, endpoint: KisEndpoint, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>? = null): KisReply
}

/**
 * Sends KIS requests with Spring RestClient. Uses its own plain RestClient (not the observed internal one),
 * so no trace headers or internal signatures ever go to KIS. Only [KisEndpoint] operations on paper domains.
 */
class RestClientKisTransport(
    private val mapper: JsonMapper,
    private val baseUrls: KisBaseUrls,
    private val scheduler: KisRequestScheduler = KisRequestScheduler(),
    private val rest: RestClient = defaultRestClient(),
) : KisTransport {
    private class Raw(val status: Int, val continuation: String, val body: String)

    override fun exchange(environment: InvestEnvironment, endpoint: KisEndpoint, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
        require((body != null) == (endpoint.method == "POST")) { "${endpoint.name} must be ${endpoint.method}" }
        val base = baseUrls.forEnvironment(environment)
        val suffix = if (query.isEmpty()) "" else query.entries.joinToString("&", "?") {
            URLEncoder.encode(it.key, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8)
        }
        val uri = URI.create(base + endpoint.path + suffix)
        val spec = if (body == null) rest.get().uri(uri) else rest.post().uri(uri).body(mapper.writeValueAsString(body))
        spec.header("content-type", "application/json; charset=utf-8")
        headers.forEach { (key, value) -> spec.header(key, value) }
        val raw = try {
            scheduler.execute {
                spec.exchange(RestClient.RequestHeadersSpec.ExchangeFunction { _, response ->
                    Raw(response.statusCode.value(), response.headers.getFirst("tr_cont").orEmpty(),
                        response.body.readAllBytes().toString(StandardCharsets.UTF_8))
                })
            }
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            throw KisFailure(KisErrorKind.UPSTREAM_UNREACHABLE, "계좌 조회 대기가 중단되었습니다. 다시 조회해 주세요.")
        } catch (_: RestClientException) {
            throw KisFailure(KisErrorKind.UPSTREAM_UNREACHABLE)
        }
        if (raw.status == 429) throw KisFailure(KisErrorKind.RATE_LIMITED)
        if (raw.status !in 200..299) throw httpFailure(raw.body)
        val json = try { mapper.readTree(raw.body) } catch (_: RuntimeException) {
            throw KisFailure(KisErrorKind.INVALID_RESPONSE)
        }
        if (json == null || !json.isObject) throw KisFailure(KisErrorKind.INVALID_RESPONSE, "증권사 응답 형식이 올바르지 않습니다.")
        return KisReply(json, raw.continuation)
    }

    internal fun httpFailure(body: String): KisFailure {
        val code = try { mapper.readTree(body)?.get("msg_cd")?.asString() } catch (_: RuntimeException) { null }
        return KisFailure(KisErrorKind.UPSTREAM_HTTP_ERROR, brokerCode = code)
    }

    companion object {
        fun defaultRestClient(connect: Duration = Duration.ofSeconds(10), read: Duration = Duration.ofSeconds(15)): RestClient {
            val http = HttpClient.newBuilder().connectTimeout(connect).build()
            return RestClient.builder().requestFactory(JdkClientHttpRequestFactory(http).apply { setReadTimeout(read) }).build()
        }
    }
}
