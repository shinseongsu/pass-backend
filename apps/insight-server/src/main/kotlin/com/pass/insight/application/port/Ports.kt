package com.pass.insight.application.port

import com.pass.insight.domain.CompanyRef
import com.pass.insight.domain.Filing
import com.pass.insight.domain.StockRef
import java.time.Instant
import java.time.LocalDate

/** A source answered in a way that ends this run for it (DART 020·010·011·012·800, EDGAR 403·429). [code] is logged and shown. */
class SourceStop(val code: String, val untilTomorrow: Boolean = false) : RuntimeException(code, null, false, false)

/** One listed stock of instrument-server (07 C4 수집 대상). */
data class ListedStock(val market: String, val exchange: String, val symbol: String, val nameKo: String, val nameEn: String?)

/** instrument's `GET /internal/v1/instruments/listed?market=`. */
fun interface Instruments {
    fun listed(market: String): List<ListedStock>
}

/** DART OpenAPI (07 C4). [enabled] = a key is set; without it the source is `SKIPPED` and never called. */
interface DartSource {
    val enabled: Boolean
    /** 종목코드(6자리) → 고유번호(8자리), `corpCode.xml`. */
    fun corpCodes(): Map<String, String>
    /** `list.json` without `corp_code`: every filing received in [from]..[to], newest first, page by page. */
    fun page(from: LocalDate, to: LocalDate, page: Int): DartPage
    /** `company.json`: name and 업종코드. */
    fun company(corpCode: String): DartCompany?
    /** `document.xml` (ZIP) as plain text; empty when there is no file. */
    fun document(receiptNo: String): String
    /** The DART viewer page of a filing (공식 개발가이드: `https://dart.fss.or.kr/dsaf001/main.do?rcpNo=<접수번호>`). */
    fun viewerUrl(receiptNo: String): String
}

data class DartItem(val receiptNo: String, val corpCode: String?, val corpName: String, val stockCode: String?, val reportName: String,
                    val filer: String?, val receivedOn: String, val remark: String?)

data class DartPage(val items: List<DartItem>, val totalPages: Int)

data class DartCompany(val corpCode: String, val name: String, val industryCode: String?)

/** SEC EDGAR (07 C4). [enabled] = a User-Agent is set. */
interface EdgarSource {
    val enabled: Boolean
    /** Ticker (normalized `BRK-B`) → CIK (10 digits), `company_tickers.json`. */
    fun ciks(): Map<String, String>
    fun submissions(cik: String): EdgarCompany?
    /** Plain text of the filing's primary document (HTML); empty when missing. */
    fun primaryText(cik: String, accession: String, primaryDocument: String): String
    /** `Archives/edgar/data/<CIK>/<accession without dashes>/<primaryDocument>` on the SEC site. */
    fun viewerUrl(cik: String, accession: String, primaryDocument: String): String
}

data class EdgarCompany(val cik: String, val name: String, val sic: String?, val sicDescription: String?, val filings: List<EdgarFiling>)

data class EdgarFiling(val accession: String, val form: String, val filingDate: LocalDate, val acceptedAt: Instant?, val items: String,
                       val primaryDocument: String)

/** Mongo `raw_docs` and `collect_runs` (07 C4): the 원문, the answer every copy is rebuilt from. */
interface FilingStore {
    /** Insert or replace by docId; true when it was new or its text changed. */
    fun upsert(filing: Filing): Boolean
    fun find(docId: String): Filing?
    fun recent(symbol: StockRef?, from: Instant?, limit: Int): List<Filing>
    /** Title search when Elasticsearch is down (07 C10). */
    fun titleLike(words: String, symbol: StockRef?, limit: Int): List<Filing>
    fun all(batch: Int, each: (List<Filing>) -> Unit)
    fun countsBySymbol(market: String, since: Instant, limit: Int): List<Pair<String, Long>>
    fun recordRun(run: CollectRun)
    fun lastRuns(): Map<String, CollectRun>
    /** 보관 1년 (07 E-6): filings published before [before]; returns how many went. */
    fun deleteOlderThan(before: Instant): Long
}

data class CollectRun(val source: String, val startedAt: Instant, val finishedAt: Instant, val result: String, val fetched: Int,
                      val inserted: Int, val errorCode: String?, val traceId: String?)

/** Elasticsearch `insight-docs` (07 C4): BM25 only. */
interface SearchIndex {
    fun index(filing: Filing)
    fun search(query: String, symbol: StockRef?, from: Instant?, limit: Int): List<SearchHit>
    /** Drops the index and makes it again (rebuilt from Mongo). */
    fun recreate()
    fun deleteOlderThan(before: Instant)
}

data class SearchHit(val docId: String, val source: String, val title: String, val symbols: List<StockRef>, val companyName: String?,
                     val publishedAt: Instant, val url: String, val snippet: String?)

/** Neo4j (07 C4 그래프). Every write is MERGE: writing twice changes nothing. */
interface Graph {
    fun stocks(stocks: List<ListedStock>)
    fun company(stock: StockRef, company: CompanyRef)
    fun filing(filing: Filing)
    fun corporateAction(action: GraphAction)
    fun view(stock: StockRef, peers: Int, documents: Int): GraphView?
    fun deleteDocumentsOlderThan(before: Instant)
}

data class GraphAction(val actionId: String, val version: Long, val stock: StockRef, val type: String, val status: String,
                       val recordDate: LocalDate?, val exDate: LocalDate?, val effectiveDate: LocalDate?, val payDate: LocalDate?,
                       val ratio: String?, val cashPerShare: String?, val currency: String?)

data class GraphView(val stock: GraphStock, val company: CompanyRef?, val peers: List<GraphStock>, val documents: List<GraphDocument>,
                     val peerDocuments: List<GraphDocument>, val corporateActions: List<GraphAction>)

/** [exchange]: KRX, NASD, NYSE, AMEX (instrument's), null when only a filing or an action named the stock. */
data class GraphStock(val market: String, val symbol: String, val name: String?, val exchange: String?)

data class GraphDocument(val docId: String, val title: String, val publishedAt: Instant, val symbol: String?, val url: String?)

/** MySQL `insight` (07 C4): sources, issuer map, ranking settings. */
interface InsightTables {
    fun source(code: String): SourceRow?
    fun sources(): List<SourceRow>
    fun saveSource(row: SourceRow)
    fun issuer(stock: StockRef): IssuerRow?
    fun saveIssuer(row: IssuerRow)
    fun ranking(code: String): RankingSetting?
}

data class SourceRow(val code: String, val enabled: Boolean, val pollIntervalSec: Int, val cursorValue: String?, val pausedUntil: LocalDate?,
                     val lastRunAt: Instant?, val lastResult: String?, val lastError: String?)

data class IssuerRow(val market: String, val symbol: String, val dartCorpCode: String?, val secCik: String?, val companyName: String?,
                     val sectorCode: String?, val sectorName: String?, val checkedOn: LocalDate?)

data class RankingSetting(val code: String, val windowSec: Long, val topN: Int, val enabled: Boolean)

/** Redis (07 C5): short-lived copies of rankings and search answers. A failure is a miss. */
interface ResultCache {
    fun get(key: String): String?
    fun put(key: String, value: String, seconds: Long)
}
