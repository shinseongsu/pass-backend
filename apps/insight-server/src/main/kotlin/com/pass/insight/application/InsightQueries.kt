package com.pass.insight.application

import com.pass.insight.application.port.FilingStore
import com.pass.insight.application.port.ResultCache
import com.pass.insight.application.port.SearchHit
import com.pass.insight.application.port.SearchIndex
import com.pass.insight.domain.Filing
import com.pass.insight.domain.StockRef
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.springframework.stereotype.Service
import tools.jackson.databind.json.JsonMapper

/** One filing in a list or a search answer (no body). [snippet] is the matching part of the text, when searched. */
data class DocumentItem(val docId: String, val source: String, val title: String, val stocks: List<StockLabel>, val companyName: String?,
                        val publishedAt: Instant, val url: String, val snippet: String? = null)

/** [degraded]: Elasticsearch did not answer and the titles in Mongo were searched instead (07 C10). */
data class DocumentList(val items: List<DocumentItem>, val degraded: Boolean = false)

/**
 * One filing (`GET /documents/{docId}`), shown with its source and link (출처 표시). [textShown] false: the source's text is
 * not shown to users ([InsightSettings.textShownSources]); [body] is empty and the link is the way to read it.
 */
data class DocumentDetail(val docId: String, val source: String, val title: String, val stocks: List<StockLabel>, val companyName: String?,
                          val publishedAt: Instant, val url: String, val body: String, val textShown: Boolean)

/**
 * 문서 목록·원문·검색 (07 C6). Filings are public disclosures, the same for every signed-in user; no account data is read.
 * Search is BM25 in Elasticsearch, cached 5 minutes in Redis; when Elasticsearch fails, titles in Mongo are searched.
 */
@Service
class InsightQueries(
    private val store: FilingStore,
    private val search: SearchIndex,
    private val cache: ResultCache,
    private val settings: InsightSettings,
    private val mapper: JsonMapper,
    private val log: InsightLog,
    private val meters: io.micrometer.core.instrument.MeterRegistry,
    private val directory: StockDirectory,
) {
    fun documents(market: String?, symbol: String?, from: LocalDate?, limit: Int?): DocumentList {
        val stock = stock(market, symbol)
        return DocumentList(store.recent(stock, from?.atStartOfDay(SEOUL)?.toInstant(), size(limit)).map(::item))
    }

    fun document(docId: String): DocumentDetail {
        val filing = store.find(docId) ?: throw InsightFailure(404, "DOCUMENT_NOT_FOUND", "공시를 찾을 수 없어요.")
        val shown = filing.source in settings.textShownSources
        return DocumentDetail(filing.docId, filing.source, filing.title, filing.symbols.map(directory::label), filing.company?.name, filing.publishedAt,
            filing.url, if (shown) filing.body else "", shown)
    }

    fun search(query: String?, market: String?, symbol: String?, from: LocalDate?, limit: Int?): DocumentList {
        val words = query?.trim().orEmpty()
        if (words.length !in 1..100) throw InsightFailure(400, "QUERY_INVALID", "검색어는 1~100자로 적어 주세요.")
        val stock = stock(market, symbol)
        val size = size(limit)
        val key = "insight:search:" + Filing.hash("$words|${stock?.key()}|$from", size.toString())
        cache.get(key)?.let { cached -> return mapper.readValue(cached, DocumentList::class.java) }
        val started = System.nanoTime()
        val answer = try {
            DocumentList(search.search(words, stock, from?.atStartOfDay(SEOUL)?.toInstant(), size).map(::item))
        } catch (failure: RuntimeException) {
            log.warn("insight.search.degraded", "errorClass" to failure.javaClass.simpleName)
            DocumentList(store.titleLike(words, stock, size).map(::item), degraded = true)
        }
        val mode = if (answer.degraded) "mongo" else "bm25"
        meters.timer("pass.insight.search.latency", "mode", mode).record(java.time.Duration.ofNanos(System.nanoTime() - started))
        log.info("insight.search", "mode" to mode, "hits" to answer.items.size, "ms" to (System.nanoTime() - started) / 1_000_000)
        if (!answer.degraded) cache.put(key, mapper.writeValueAsString(answer), settings.searchCacheSeconds)
        return answer
    }

    private fun item(filing: Filing) = DocumentItem(filing.docId, filing.source, filing.title, filing.symbols.map(directory::label),
        filing.company?.name, filing.publishedAt, filing.url)

    private fun item(hit: SearchHit) = DocumentItem(hit.docId, hit.source, hit.title, hit.symbols.map(directory::label), hit.companyName,
        hit.publishedAt, hit.url, hit.snippet.takeIf { hit.source in settings.textShownSources })

    private fun size(limit: Int?) = (limit ?: 20).coerceIn(1, 50)

    companion object {
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        private val SYMBOL = Regex("[A-Z0-9.\\-]{1,16}")

        /** (market, symbol) from the query, both or neither. Markets with filings: DOMESTIC, OVERSEAS. */
        fun stock(market: String?, symbol: String?): StockRef? {
            if (market.isNullOrBlank() && symbol.isNullOrBlank()) return null
            val m = market?.trim()?.uppercase()
            val s = symbol?.trim()?.uppercase()
            if (m !in setOf("DOMESTIC", "OVERSEAS") || s == null || !SYMBOL.matches(s)) {
                throw InsightFailure(400, "SYMBOL_INVALID", "시장(DOMESTIC·OVERSEAS)과 종목 코드를 함께 적어 주세요.")
            }
            return StockRef(m!!, s)
        }
    }
}
