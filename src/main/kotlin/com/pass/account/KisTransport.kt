package com.pass.account

import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.time.Duration

class KisReply(val body: JsonNode, val continuation: String)
interface KisTransport {
    fun exchange(domain: String, path: String, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>? = null): KisReply
}

@Component
class HttpKisTransport(private val mapper: JsonMapper) : KisTransport {
    private val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build()
    override fun exchange(domain: String, path: String, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
        // The only outbound operations in this application: token issuance and account reads.
        require(domain in InvestEnvironment.entries.map { it.domain })
        require(path in setOf("/oauth2/tokenP", InvestEnvironment.KR_DEMO.path, InvestEnvironment.US_DEMO.path))
        require((body != null) == (path == "/oauth2/tokenP"))
        val suffix = if (query.isEmpty()) "" else query.entries.joinToString("&", "?") {
            URLEncoder.encode(it.key, StandardCharsets.UTF_8) + "=" + URLEncoder.encode(it.value, StandardCharsets.UTF_8)
        }
        val builder = HttpRequest.newBuilder(URI.create(domain + path + suffix)).timeout(Duration.ofSeconds(15))
            .header("content-type", "application/json; charset=utf-8")
        headers.forEach { (key, value) -> builder.header(key, value) }
        if (body == null) builder.GET() else builder.POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
        val response = try { client.send(builder.build(), HttpResponse.BodyHandlers.ofString()) }
        catch (_: Exception) { throw AccountFailure("UPSTREAM_UNREACHABLE", "증권사 서버에 연결하지 못했습니다. 잠시 후 다시 조회해 주세요.") }
        if (response.statusCode() == 429) throw AccountFailure("RATE_LIMITED", "조회 요청이 많습니다. 잠시 후 다시 조회해 주세요.", 429)
        if (response.statusCode() !in 200..299) throw AccountFailure("UPSTREAM_HTTP_ERROR", "증권사 서버에서 조회 요청을 처리하지 못했습니다.")
        val json = try { mapper.readTree(response.body()) } catch (_: Exception) {
            throw AccountFailure("INVALID_RESPONSE", "증권사 응답을 확인할 수 없습니다. 잠시 후 다시 조회해 주세요.")
        }
        if (json == null || !json.isObject) throw AccountFailure("INVALID_RESPONSE", "증권사 응답 형식이 올바르지 않습니다.")
        return KisReply(json, response.headers().firstValue("tr_cont").orElse(""))
    }
}
