package com.pass.instrument.infrastructure.search

import com.pass.instrument.application.port.SearchHit
import com.pass.instrument.application.port.SearchIndex
import com.pass.instrument.domain.Chosung
import com.pass.instrument.domain.Instrument
import com.pass.support.logging.field
import java.net.URI
import java.net.http.HttpClient
import java.time.Duration
import java.util.Base64
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.http.HttpStatusCode
import org.springframework.http.MediaType
import org.springframework.http.client.JdkClientHttpRequestFactory
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/** `pass.instrument.search.*`: Elasticsearch with the server's own account (01 부록 C). */
@ConfigurationProperties("pass.instrument.search")
data class SearchSettings(val url: URI = URI("http://127.0.0.1:9200"), val username: String = "", val password: String = "")

/**
 * The search copy in Elasticsearch over its REST API with Spring RestClient (03-조회-계좌-종목.md 4.3).
 * Reads and writes go through the alias `instrument`; the real index is `instrument-v1`. Writes use the row version as
 * an external version, so a late write never replaces a newer one.
 */
@Component
class ElasticsearchIndex(settings: SearchSettings, builder: RestClient.Builder, private val mapper: JsonMapper) : SearchIndex {
    private val log = LoggerFactory.getLogger("instrument.search")
    private val http = builder.clone().baseUrl(settings.url.toString())
        .requestFactory(JdkClientHttpRequestFactory(HttpClient.newBuilder().connectTimeout(TIMEOUT).build()).apply { setReadTimeout(TIMEOUT) })
        .defaultHeaders { headers ->
            if (settings.username.isNotBlank()) {
                headers.set("Authorization", "Basic " + Base64.getEncoder().encodeToString("${settings.username}:${settings.password}".toByteArray()))
            }
        }
        .build()

    /** Creates `instrument-v1` with its mapping and the alias when the alias does not exist yet. */
    fun ensureIndex() {
        val exists = http.head().uri("/_alias/$ALIAS").exchange { _, response -> response.statusCode.is2xxSuccessful }
        if (exists == true) return
        val body = javaClass.getResourceAsStream("/search/instrument-index.json")!!.use { String(it.readAllBytes()) }
        http.put().uri("/$INDEX").contentType(MediaType.APPLICATION_JSON).body(body).retrieve().toBodilessEntity()
        log.atInfo().field("event", "instrument.search.index_created").field("result", "ok").field("index", INDEX).log("instrument.search.index_created")
    }

    // 19-d C-13: coins stay out of the search copy (Upbit names are not shown to other users through search).
    override fun index(instruments: List<Instrument>) = indexShown(instruments.filter { it.market != "CRYPTO" })

    private fun indexShown(instruments: List<Instrument>) {
        if (instruments.isEmpty()) return
        try {
            val lines = instruments.joinToString("\n", postfix = "\n") { instrument ->
                val action = mapOf("index" to mapOf("_index" to ALIAS, "_id" to instrument.instrumentId.toString(),
                    "version" to instrument.version, "version_type" to "external"))
                mapper.writeValueAsString(action) + "\n" + mapper.writeValueAsString(document(instrument))
            }
            val result = http.post().uri("/_bulk").contentType(MediaType.parseMediaType("application/x-ndjson")).body(lines)
                .retrieve().body(String::class.java)
            // 409 = the index already holds this or a newer version: nothing to do.
            val items = mapper.readTree(result).path("items")
            val failed = (0 until items.size()).count { items.get(it).path("index").path("status").asInt(200).let { s -> s >= 300 && s != 409 } }
            if (failed > 0) warn("partial", failed)
        } catch (failure: RuntimeException) {
            // The search copy may lag; MySQL stays right and `reindex-search` rebuilds the copy.
            warn(failure.javaClass.simpleName, instruments.size)
        }
    }

    override fun search(query: String, market: String?, limit: Int): List<SearchHit> {
        val filters = buildList {
            add(mapOf("term" to mapOf("listed" to true)))
            market?.let { add(mapOf("term" to mapOf("market" to it))) }
        }
        val should = if (Chosung.isInitialsOnly(query)) {
            listOf(mapOf("prefix" to mapOf("nameKoChosung" to query.filterNot { it.isWhitespace() })))
        } else listOf(
            mapOf("term" to mapOf("symbol" to mapOf("value" to query.uppercase(), "boost" to 10))),
            mapOf("match" to mapOf("symbol.prefix" to mapOf("query" to query, "boost" to 5))),
            mapOf("match" to mapOf("nameKo.prefix" to mapOf("query" to query, "boost" to 4))),
            mapOf("match" to mapOf("nameKo" to mapOf("query" to query, "boost" to 2))),
            // Inside a word ("하이닉" in SK하이닉스): every 2-3 letter piece of the query must be in the name.
            mapOf("match" to mapOf("nameKo.infix" to mapOf("query" to query, "operator" to "and", "boost" to 1.5))),
            mapOf("match" to mapOf("nameEn.prefix" to mapOf("query" to query, "boost" to 1))),
        )
        val request = mapOf("size" to limit, "query" to mapOf("bool" to mapOf("filter" to filters, "should" to should, "minimum_should_match" to 1)))
        val body = http.post().uri("/$ALIAS/_search").contentType(MediaType.APPLICATION_JSON).body(mapper.writeValueAsString(request))
            .retrieve().onStatus(HttpStatusCode::isError) { _, response -> throw IllegalStateException("search failed: ${response.statusCode}") }
            .body(String::class.java)
        val hits = mapper.readTree(body).path("hits").path("hits")
        return (0 until hits.size()).map { hits.get(it).path("_source") }.map { s ->
            SearchHit(s.path("instrumentId").asLong(), s.path("market").asString(), s.path("exchange").asString(), s.path("symbol").asString(),
                s.path("nameKo").asString(), s.path("nameEn").asString("").ifEmpty { null }, s.path("type").asString(), s.path("listed").asBoolean())
        }
    }

    private fun document(instrument: Instrument) = mapOf(
        "instrumentId" to instrument.instrumentId, "market" to instrument.market, "exchange" to instrument.exchange,
        "type" to instrument.instrumentType, "symbol" to instrument.symbol, "stdCode" to instrument.stdCode,
        "nameKo" to instrument.nameKo, "nameKoChosung" to Chosung.of(instrument.nameKo), "nameEn" to instrument.nameEn,
        "listed" to instrument.listed, "version" to instrument.version,
    )

    private fun warn(reason: String, count: Int) {
        log.atWarn().field("event", "instrument.search.index_failed").field("result", "failed").field("errorClass", reason)
            .field("count", count).log("instrument.search.index_failed")
    }

    private companion object {
        const val ALIAS = "instrument"
        const val INDEX = "instrument-v1"
        val TIMEOUT: Duration = Duration.ofSeconds(3)
    }
}
