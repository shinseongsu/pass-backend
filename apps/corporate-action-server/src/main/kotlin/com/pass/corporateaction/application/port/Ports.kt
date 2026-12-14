package com.pass.corporateaction.application.port

import com.pass.contracts.internal.broker.CorporateActionApplyRequest
import com.pass.contracts.internal.broker.CorporateActionApplyResult
import com.pass.core.Market
import com.pass.corporateaction.domain.CorporateAction
import java.time.Instant
import java.time.LocalDate

/** `corporate_action` and `collect_run`. Callers run inside a transaction for writes. */
interface ActionStore {
    fun bySource(source: String, sourceKey: String): CorporateAction?
    fun find(id: String): CorporateAction?
    fun lock(id: String): CorporateAction?
    fun insert(action: CorporateAction)
    fun save(action: CorporateAction)
    /** Confirmed, not held actions that may still have a step (SCHEDULED, ENTITLED). */
    fun open(): List<CorporateAction>
    fun recent(limit: Int): List<CorporateAction>
    fun recordRun(run: CollectRun)
    fun lastRuns(): List<CollectRun>
}

data class CollectRun(val source: String, val startedAt: Instant, val finishedAt: Instant, val result: String, val fetched: Int,
                      val upserted: Int, val errorCode: String?)

/** `corporate-action.schedule` through the outbox, in the caller's transaction (07 D8). */
fun interface ScheduleEvents {
    fun publish(action: CorporateAction, phase: String)
}

/** broker-virtual (아키텍처 F-11): the held symbols to watch, and the apply API. */
interface VirtualLedger {
    fun heldSymbols(market: Market): List<String>
    fun apply(request: CorporateActionApplyRequest): CorporateActionApplyResult
}

/** instrument's trading days; null for a day the calendar does not know. */
fun interface TradingCalendar {
    fun days(market: Market, from: LocalDate, to: LocalDate): Map<LocalDate, Boolean>
}

/** DART OpenAPI (07 C4·D4). [enabled] = a key is set. Failures that should stop today's DART run are [SourceStop]. */
interface DartSource {
    val enabled: Boolean
    /** 종목코드(6자리) → 고유번호(8자리), from `corpCode.xml`. */
    fun corpCodes(): Map<String, String>
    fun list(corpCode: String, from: LocalDate, to: LocalDate): List<DartItem>
    /** The original document (`document.xml` ZIP) as text. */
    fun document(receiptNo: String): String
}

data class DartItem(val receiptNo: String, val reportName: String, val stockCode: String?, val remark: String?)

/** SEC EDGAR (07 C4·D4). [enabled] = a User-Agent is set. */
interface EdgarSource {
    val enabled: Boolean
    /** Ticker → CIK (10 digits), from `company_tickers.json`. */
    fun ciks(): Map<String, String>
    fun eightKs(cik: String, since: LocalDate): List<EdgarFiling>
    /** Plain text of the filing's EX-99.1, null when it has none. */
    fun exhibit991(cik: String, accession: String): String?
}

data class EdgarFiling(val accession: String, val filingDate: LocalDate, val items: String)

/** A source answered in a way that ends this run for it (DART 020 한도, 010·011·012 키 문제, 800 점검; EDGAR 403). */
class SourceStop(val code: String) : RuntimeException(code, null, false, false)
