package com.pass.insight.application

import com.pass.insight.application.port.DartItem
import com.pass.insight.application.port.DartSource
import com.pass.insight.application.port.FilingStore
import com.pass.insight.application.port.Graph
import com.pass.insight.application.port.InsightTables
import com.pass.insight.application.port.Instruments
import com.pass.insight.application.port.IssuerRow
import com.pass.insight.application.port.ListedStock
import com.pass.insight.application.port.SourceRow
import com.pass.insight.domain.Bodies
import com.pass.insight.domain.CompanyRef
import com.pass.insight.domain.DartBodies
import com.pass.insight.domain.Filing
import com.pass.insight.domain.StockRef
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import org.springframework.stereotype.Service

/**
 * 국내 공시 수집 (07 C4·C9, 17단계). Target = instrument's listed domestic stocks (not who holds what: search results must
 * not tell one user what another holds). One `list.json` without `corp_code` reads every filing of the days since the
 * cursor, newest first; it stops at the last receipt number seen (cursor). Filings of target stocks are stored in Mongo,
 * with the text of `document.xml` unless the report is a big one ([DartBodies]), then indexed. Company name and 업종코드 come
 * from `company.json` once a month per stock (a few per run).
 */
@Service
class DartCollector(
    private val dart: DartSource,
    private val instruments: Instruments,
    private val tables: InsightTables,
    private val store: FilingStore,
    private val indexer: IndexService,
    private val graph: Graph,
    private val runner: SourceRunner,
    private val settings: InsightSettings,
    private val log: InsightLog,
    private val clock: Clock,
) {
    fun collect(): RunSummary = runner.run(SOURCE, dart.enabled) { row, counts -> collect(row, counts) }

    private fun collect(row: SourceRow, counts: RunCounts) {
        val stocks = instruments.listed("DOMESTIC").associateBy { it.symbol }
        runCatching { graph.stocks(stocks.values.toList()) }.onFailure { log.warn("insight.graph.failed", "errorClass" to it.javaClass.simpleName) }
        val companies = companies(stocks)
        val cursor = row.cursorValue
        val today = LocalDate.now(clock.withZone(SEOUL))
        // Without corp_code DART answers 3 months at most (공식 개발가이드): an older cursor starts there.
        val from = maxOf(cursor?.take(8)?.let { LocalDate.parse(it, DAY) } ?: today.minusDays(settings.dartLookbackDays), today.minusDays(89))
        var newest = cursor
        var page = 1
        var pages: Int
        reading@ do {
            val answer = dart.page(from, today, page)
            pages = answer.totalPages
            for (item in answer.items) {
                if (cursor != null && item.receiptNo <= cursor) break@reading
                counts.fetched++
                if (newest == null || item.receiptNo > newest) newest = item.receiptNo
                val stock = item.stockCode?.let(stocks::get) ?: continue
                if (store.find(Filing.dartId(item.receiptNo)) != null) continue
                val filing = filing(item, stock, companies[stock.symbol])
                if (store.upsert(filing)) {
                    counts.inserted++
                    indexer.index(filing)
                }
            }
            page++
        } while (page <= minOf(pages, settings.dartMaxPages))
        if (pages > settings.dartMaxPages) log.warn("insight.collect.truncated", "source" to SOURCE, "pages" to pages)
        counts.cursor = newest
    }

    private fun filing(item: DartItem, stock: ListedStock, company: CompanyRef?): Filing {
        val body = if (DartBodies.wanted(item.reportName)) Bodies.cut(dart.document(item.receiptNo)) else ""
        val title = item.reportName.trim()
        val published = LocalDate.parse(item.receivedOn, DAY).atStartOfDay(SEOUL).toInstant()
        val raw = mapOf("rcept_no" to item.receiptNo, "corp_code" to item.corpCode, "corp_name" to item.corpName, "stock_code" to item.stockCode,
            "report_nm" to item.reportName, "flr_nm" to item.filer, "rcept_dt" to item.receivedOn, "rm" to item.remark)
        return Filing(Filing.dartId(item.receiptNo), SOURCE, Filing.DISCLOSURE, "ko", title, body, listOf(StockRef(stock.market, stock.symbol)),
            company ?: item.corpCode?.let { CompanyRef(it, item.corpName) }, published, dart.viewerUrl(item.receiptNo), raw, Filing.hash(title, body))
    }

    /** 종목 ↔ DART 고유번호 and the company (issuer_map), refreshed monthly; at most a few company.json calls per run. */
    private fun companies(stocks: Map<String, ListedStock>): Map<String, CompanyRef> {
        val codes = dart.corpCodes()
        val today = LocalDate.now(clock.withZone(SEOUL))
        var calls = 0
        return stocks.values.mapNotNull { stock ->
            val code = codes[stock.symbol] ?: return@mapNotNull null
            val ref = StockRef(stock.market, stock.symbol)
            var issuer = tables.issuer(ref)
            val stale = issuer?.checkedOn?.isAfter(today.minusDays(30)) != true || issuer.dartCorpCode != code
            if (stale && calls < settings.companyCallsPerRun) {
                calls++
                val company = dart.company(code)
                issuer = IssuerRow(stock.market, stock.symbol, code, issuer?.secCik, company?.name ?: stock.nameKo,
                    company?.industryCode?.let { "KSIC:$it" }, null, today)
                tables.saveIssuer(issuer)
                val graphRef = CompanyRef(code, issuer.companyName ?: stock.nameKo, issuer.sectorCode, null)
                runCatching { graph.company(ref, graphRef) }
            }
            issuer?.let { stock.symbol to CompanyRef(code, it.companyName ?: stock.nameKo, it.sectorCode, it.sectorName) }
        }.toMap()
    }

    companion object {
        const val SOURCE = "DART"
        private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        private val DAY: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
    }
}
