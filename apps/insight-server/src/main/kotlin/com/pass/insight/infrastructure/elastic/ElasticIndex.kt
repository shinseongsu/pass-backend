package com.pass.insight.infrastructure.elastic

import com.pass.insight.application.port.SearchHit
import com.pass.insight.application.port.SearchIndex
import com.pass.insight.domain.Chunks
import com.pass.insight.domain.Filing
import com.pass.insight.domain.StockRef
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration
import java.time.Instant
import java.util.Base64
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** `pass.insight.search.*`: Elasticsearch with the server's own account `insight_app` (01 부록 C). */
@ConfigurationProperties("pass.insight.search")
data class SearchSettings(val url: URI = URI("http://127.0.0.1:9200"), val username: String = "", val password: String = "")

/**
 * `insight-docs` (07 C4) over the REST API with Spring RestClient, like instrument search. One row per chunk
 * (`<docId>#<n>`, n from 0, each with the title); the alias points at `insight-docs-v1`. Search is BM25 over title (×3) and text, Korean (nori)
 * and English analyzers, one hit per filing (collapse on docId) with the best matching piece as the snippet.
 */
class ElasticIndex(settings: SearchSettings, builder: RestClient.Builder, private val mapper: JsonMapper) : SearchIndex {
    private val http = builder.clone().baseUrl(settings.url.toString())
        .requestFactory(JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build()).apply { setReadTimeout(TIMEOUT) })
        .defaultHeaders { headers ->
            if (settings.username.isNotBlank()) {
                headers.set("Authorization", "Basic " + Base64.getEncoder().encodeToString("${settings.username}:${settings.password}".toByteArray()))
            }
        }.build()

    /** Makes `insight-docs-v1` and the alias when the alias does not exist. */
    fun ensureIndex() {
        val exists = http.head().uri("/_alias/$ALIAS").exchange { _, response -> response.statusCode.is2xxSuccessful }
        if (exists == true) return
        val body = javaClass.getResourceAsStream("/search/insight-docs-index.json")!!.use { String(it.readAllBytes()) }
        http.put().uri("/$INDEX").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity()
        http.post().uri("/_aliases").contentType(MediaType.APPLICATION_JSON)
            .body(mapper.writeValueAsString(mapOf("actions" to listOf(mapOf("add" to mapOf("index" to INDEX, "alias" to ALIAS))))))
            .retrieve().toBodilessEntity()
    }

    override fun recreate() {
        http.delete().uri("/$INDEX").exchange { _, _ -> null }
        ensureIndex()
    }

    override fun deleteOlderThan(before: Instant) {
        http.post().uri("/$ALIAS/_delete_by_query").contentType(MediaType.APPLICATION_JSON)
            .body(mapper.writeValueAsString(mapOf("query" to mapOf("range" to mapOf("publishedAt" to mapOf("lt" to before.toString()))))))
            .retrieve().toBodilessEntity()
    }

    override fun index(filing: Filing) {
        val chunks = Chunks.of(filing.body)
        // A changed filing may have fewer chunks: drop the old rows first.
        http.post().uri("/$ALIAS/_delete_by_query?refresh=true").contentType(MediaType.APPLICATION_JSON)
            .body(mapper.writeValueAsString(mapOf("query" to mapOf("term" to mapOf("docId" to filing.docId))))).retrieve().toBodilessEntity()
        val lines = buildString {
            chunks.forEachIndexed { n, text ->
                append(mapper.writeValueAsString(mapOf("index" to mapOf("_index" to ALIAS, "_id" to "${filing.docId}#$n")))).append('\n')
                append(mapper.writeValueAsString(row(filing, n, text))).append('\n')
            }
        }
        val answer = http.post().uri("/_bulk?refresh=wait_for").contentType(MediaType.parseMediaType("application/x-ndjson")).body(lines)
            .retrieve().body(String::class.java)
        check(!mapper.readTree(answer).path("errors").asBoolean(false)) { "bulk index failed" }
    }

    override fun search(query: String, symbol: StockRef?, from: Instant?, limit: Int): List<SearchHit> {
        val filters = buildList {
            symbol?.let { add(mapOf("term" to mapOf("symbols" to it.key()))) }
            from?.let { add(mapOf("range" to mapOf("publishedAt" to mapOf("gte" to it.toString())))) }
        }
        val request = mapOf(
            "size" to limit,
            "query" to mapOf("bool" to mapOf("filter" to filters, "must" to listOf(mapOf("multi_match" to mapOf("query" to query,
                "fields" to listOf("title^3", "title.en^2", "text", "text.en")))))),
            "collapse" to mapOf("field" to "docId"),
            // Korean words match `text`, English stems (shareholders → shareholder) `text.en`: either may give the snippet.
            "highlight" to mapOf("fields" to mapOf("text" to mapOf("fragment_size" to 120, "number_of_fragments" to 1),
                "text.en" to mapOf("fragment_size" to 120, "number_of_fragments" to 1)),
                "pre_tags" to listOf(""), "post_tags" to listOf("")),
            "_source" to listOf("docId", "source", "title", "stocks", "companyName", "publishedAt", "url"),
        )
        val body = http.post().uri("/$ALIAS/_search").contentType(MediaType.APPLICATION_JSON).body(mapper.writeValueAsString(request))
            .retrieve().onStatus(HttpStatusCode::isError) { _, response -> throw IllegalStateException("search failed: ${response.statusCode}") }
            .body(String::class.java)
        val hits = mapper.readTree(body).path("hits").path("hits")
        return (0 until hits.size()).map { hits.get(it) }.map(::hit)
    }

    private fun hit(node: JsonNode): SearchHit {
        val s = node.path("_source")
        val snippet = listOf("text", "text.en").map { node.path("highlight").path(it) }.firstOrNull { it.size() > 0 }?.get(0)?.asString()
        return SearchHit(s.path("docId").asString(), s.path("source").asString(), s.path("title").asString(),
            s.path("stocks").let { a -> (0 until a.size()).map { StockRef(a.get(it).path("market").asString(), a.get(it).path("symbol").asString()) } },
            s.path("companyName").asString("").ifEmpty { null }, Instant.parse(s.path("publishedAt").asString()), s.path("url").asString(""), snippet)
    }

    private fun row(f: Filing, n: Int, text: String) = mapOf(
        "docId" to f.docId, "chunkNo" to n, "kind" to f.kind, "source" to f.source, "lang" to f.lang,
        "symbols" to f.symbols.map { it.key() }, "stocks" to f.symbols.map { mapOf("market" to it.market, "symbol" to it.symbol) },
        "companyName" to f.company?.name, "url" to f.url, "title" to f.title, "text" to text, "publishedAt" to f.publishedAt.toString(),
    )

    private companion object {
        const val ALIAS = "insight-docs"
        const val INDEX = "insight-docs-v1"
        val TIMEOUT: Duration = Duration.ofSeconds(5)
    }
}
