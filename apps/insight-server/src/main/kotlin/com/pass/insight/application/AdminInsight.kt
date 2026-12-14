package com.pass.insight.application

import com.pass.insight.application.port.CollectRun
import com.pass.insight.application.port.DartSource
import com.pass.insight.application.port.EdgarSource
import com.pass.insight.application.port.FilingStore
import com.pass.insight.application.port.InsightTables
import java.time.Instant
import java.time.LocalDate
import org.springframework.stereotype.Service

/** One source for operators: configured (key or User-Agent set — never the value), switches, cursor, last run. */
data class SourceView(val code: String, val configured: Boolean, val enabled: Boolean, val pollIntervalSec: Int, val cursor: String?,
                      val pausedUntil: LocalDate?, val lastRunAt: Instant?, val lastResult: String?, val lastError: String?, val lastRun: CollectRun?)

/** 관리자 (07 C6 `/internal/v1/admin/insight/...`, admin-server only): sources, "지금 수집", "다시 색인". */
@Service
class AdminInsight(
    private val tables: InsightTables,
    private val store: FilingStore,
    private val dart: DartSource,
    private val edgar: EdgarSource,
    private val dartCollector: DartCollector,
    private val edgarCollector: EdgarCollector,
    private val indexer: IndexService,
) {
    fun sources(): List<SourceView> {
        val runs = runCatching { store.lastRuns() }.getOrDefault(emptyMap())
        return tables.sources().map {
            SourceView(it.code, configured(it.code), it.enabled, it.pollIntervalSec, it.cursorValue, it.pausedUntil, it.lastRunAt, it.lastResult,
                it.lastError, runs[it.code])
        }
    }

    fun run(code: String): RunSummary = when (code.trim().uppercase()) {
        DartCollector.SOURCE -> dartCollector.collect()
        EdgarCollector.SOURCE -> edgarCollector.collect()
        else -> throw InsightFailure(404, "SOURCE_UNKNOWN", "없는 출처예요.")
    }

    fun reindex(): Map<String, Int> = mapOf("documents" to indexer.reindex())

    private fun configured(code: String) = when (code) {
        DartCollector.SOURCE -> dart.enabled
        EdgarCollector.SOURCE -> edgar.enabled
        else -> false
    }
}
