package com.pass.insight.application

import com.pass.insight.application.port.FilingStore
import com.pass.insight.application.port.Graph
import com.pass.insight.application.port.SearchIndex
import com.pass.insight.domain.Filing
import org.springframework.stereotype.Service

/**
 * 문서 처리 (07 C9 `doc-pipeline`, 17단계 without AI): a stored filing → search rows (BM25) → graph (MERGE). Both are
 * copies of Mongo: a failure is logged and the next 다시 색인 rebuilds them; collection never stops for them (07 C10).
 */
@Service
class IndexService(private val search: SearchIndex, private val graph: Graph, private val store: FilingStore, private val log: InsightLog) {
    fun index(filing: Filing) {
        val searched = runCatching { search.index(filing) }
            .onFailure { log.warn("insight.doc.index_failed", "docId" to filing.docId, "target" to "search", "errorClass" to it.javaClass.simpleName) }
        val graphed = runCatching { graph.filing(filing) }
            .onFailure { log.warn("insight.doc.index_failed", "docId" to filing.docId, "target" to "graph", "errorClass" to it.javaClass.simpleName) }
        log.info("insight.doc.indexed", "docId" to filing.docId, "source" to filing.source, "search" to searched.isSuccess, "graph" to graphed.isSuccess)
    }

    /** 다시 색인 (관리자): a new search index and every filing again from Mongo. */
    fun reindex(): Int {
        search.recreate()
        var count = 0
        store.all(200) { batch -> batch.forEach { index(it); count++ } }
        log.info("insight.reindex.done", "count" to count)
        return count
    }

    /** 보관 (사용자 결정 07 E-6 Mongo 원문 1년): older filings leave Mongo, the search rows and the graph together. */
    fun cleanup(now: java.time.Instant, keepDays: Long): Long {
        val before = now.minus(java.time.Duration.ofDays(keepDays))
        val deleted = store.deleteOlderThan(before)
        runCatching { search.deleteOlderThan(before) }.onFailure { log.warn("insight.cleanup.failed", "target" to "search") }
        runCatching { graph.deleteDocumentsOlderThan(before) }.onFailure { log.warn("insight.cleanup.failed", "target" to "graph") }
        log.info("insight.cleanup.done", "deleted" to deleted)
        return deleted
    }
}
