package com.pass.insight.application

import com.pass.insight.application.port.CollectRun
import com.pass.insight.application.port.FilingStore
import com.pass.insight.application.port.InsightTables
import com.pass.insight.application.port.SourceRow
import com.pass.insight.application.port.SourceStop
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.MDC
import org.springframework.stereotype.Component

/** What one collection run did (one `collect_runs` row). */
data class RunSummary(val source: String, val result: String, val fetched: Int, val inserted: Int, val errorCode: String?)

/** Counts a collector fills in; [cursor] is written only when the run ends without a stop (멈췄다 이어서, 07 C13). */
class RunCounts(var fetched: Int = 0, var inserted: Int = 0, var cursor: String? = null, val startedAt: java.time.Instant = java.time.Instant.now())

/**
 * Runs one source once (07 C9 수집, 17단계: server jobs instead of Temporal, like corporate-action D9): skipped without its
 * key or User-Agent (`SKIPPED`), off (`OFF`), paused for the day after a DART 020 or a key problem (`PAUSED`), already
 * running (`BUSY`). A [SourceStop] keeps the old cursor, so the next run reads the same filings again (stored ones are
 * not stored twice). Every run leaves a `collect_runs` row and the `source_config` result.
 */
@Component
class SourceRunner(
    private val tables: InsightTables,
    private val store: FilingStore,
    private val log: InsightLog,
    private val clock: Clock,
    private val meters: io.micrometer.core.instrument.MeterRegistry,
) {
    private val running = ConcurrentHashMap.newKeySet<String>()

    fun run(code: String, configured: Boolean, work: (SourceRow, RunCounts) -> Unit): RunSummary {
        val row = tables.source(code) ?: SourceRow(code, true, 600, null, null, null, null, null)
        val today = LocalDate.now(clock.withZone(SEOUL))
        val skip = when {
            !configured -> "SKIPPED"
            !row.enabled -> "OFF"
            row.pausedUntil?.isAfter(today) == true -> "PAUSED"
            else -> null
        }
        if (skip != null) return finish(row, row, skip, RunCounts(), null, record = false)
        if (!running.add(code)) return RunSummary(code, "BUSY", 0, 0, null)
        try {
            val counts = RunCounts(startedAt = clock.instant())
            return try {
                work(row, counts)
                finish(row, row.copy(cursorValue = counts.cursor ?: row.cursorValue, pausedUntil = null, lastError = null), "OK", counts, null)
            } catch (stop: SourceStop) {
                val paused = if (stop.untilTomorrow) today.plusDays(1) else null
                finish(row, row.copy(pausedUntil = paused, lastError = stop.code), "FAILED", counts, stop.code)
            } catch (failure: RuntimeException) {
                val code1 = failure.javaClass.simpleName.take(48)
                finish(row, row.copy(lastError = code1), "FAILED", counts, code1)
            }
        } finally {
            running.remove(code)
        }
    }

    private fun finish(before: SourceRow, after: SourceRow, result: String, counts: RunCounts, error: String?, record: Boolean = true): RunSummary {
        val now = clock.instant()
        if (record) {
            tables.saveSource(after.copy(lastRunAt = now, lastResult = result))
            runCatching { store.recordRun(CollectRun(before.code, counts.startedAt, now, result, counts.fetched, counts.inserted, error, MDC.get("traceId"))) }
        } else if (before.lastResult != result) {
            tables.saveSource(before.copy(lastResult = result))
        }
        // 07 C11: pass_insight_docs_collected_total{source}, pass_insight_source_errors_total{source,code}.
        if (counts.inserted > 0) meters.counter("pass.insight.docs.collected", "source", before.code).increment(counts.inserted.toDouble())
        if (error != null) meters.counter("pass.insight.source.errors", "source", before.code, "code", error).increment()
        log.info("insight.collect.run", "source" to before.code, "result" to result, "fetched" to counts.fetched, "inserted" to counts.inserted,
            "errorCode" to error)
        return RunSummary(before.code, result, counts.fetched, counts.inserted, error)
    }

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    }
}
