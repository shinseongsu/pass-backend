package com.pass.insight.application

import com.pass.insight.application.port.EdgarCompany
import com.pass.insight.application.port.EdgarFiling
import com.pass.insight.application.port.EdgarSource
import com.pass.insight.application.port.FilingStore
import com.pass.insight.application.port.Graph
import com.pass.insight.application.port.InsightTables
import com.pass.insight.application.port.Instruments
import com.pass.insight.application.port.IssuerRow
import com.pass.insight.application.port.SourceRow
import com.pass.insight.domain.Bodies
import com.pass.insight.domain.CompanyRef
import com.pass.insight.domain.EdgarForms
import com.pass.insight.domain.Filing
import com.pass.insight.domain.SecIds
import com.pass.insight.domain.StockRef
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import org.springframework.stereotype.Service

/**
 * 미국 공시 수집 (07 C4·C9, 17단계). Target = instrument's listed US stocks, at most [InsightSettings.edgarCompaniesPerRun]
 * a run (the oldest-checked first). For each: `company_tickers.json` CIK → `submissions` (name, SIC, recent filings) →
 * forms of [EdgarForms.COLLECTED] filed since the cursor date; current reports keep the primary document's text. The
 * client spaces requests 200 ms apart (초당 5건, half of the SEC's 10; corporate-action has the other half).
 */
@Service
class EdgarCollector(
    private val edgar: EdgarSource,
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
    fun collect(): RunSummary = runner.run(SOURCE, edgar.enabled) { row, counts -> collect(row, counts) }

    private fun collect(row: SourceRow, counts: RunCounts) {
        val listed = instruments.listed("OVERSEAS")
        runCatching { graph.stocks(listed) }.onFailure { log.warn("insight.graph.failed", "errorClass" to it.javaClass.simpleName) }
        val ciks = edgar.ciks()
        val today = LocalDate.now(clock.withZone(NEW_YORK))
        val since = row.cursorValue?.let(LocalDate::parse) ?: today.minusDays(settings.edgarLookbackDays)
        val stocks = listed.map { StockRef(it.market, it.symbol) }
            .sortedBy { tables.issuer(it)?.checkedOn ?: LocalDate.MIN }.take(settings.edgarCompaniesPerRun)
        stocks.forEach { stock ->
            val cik = ciks[SecIds.ticker(stock.symbol)] ?: return@forEach
            // A company seen for the first time (new in instrument's list, or new in EDGAR's ticker file) reads its whole
            // lookback, not only since the source cursor (found in the real run 2026-12-14: the cursor had moved on).
            val first = tables.issuer(stock)?.secCik == null
            val company = edgar.submissions(cik) ?: return@forEach
            val ref = remember(stock, company, today)
            val from = if (first) today.minusDays(settings.edgarLookbackDays) else since
            company.filings.filter { it.form in EdgarForms.COLLECTED && !it.filingDate.isBefore(from) }.forEach { filing ->
                counts.fetched++
                if (store.find(Filing.edgarId(filing.accession)) == null) {
                    val stored = filing(cik, company, filing, stock, ref)
                    if (store.upsert(stored)) {
                        counts.inserted++
                        indexer.index(stored)
                    }
                }
            }
        }
        // The next run looks one day back as well: a filing accepted late in the day is not missed.
        counts.cursor = today.minusDays(1).toString()
    }

    private fun remember(stock: StockRef, company: EdgarCompany, today: LocalDate): CompanyRef {
        val ref = CompanyRef(company.cik, company.name, company.sic?.let { "SIC:$it" }, company.sicDescription)
        val issuer = tables.issuer(stock)
        tables.saveIssuer(IssuerRow(stock.market, stock.symbol, issuer?.dartCorpCode, company.cik, company.name, ref.sectorCode, ref.sectorName, today))
        runCatching { graph.company(stock, ref) }
        return ref
    }

    private fun filing(cik: String, company: EdgarCompany, filing: EdgarFiling, stock: StockRef, ref: CompanyRef): Filing {
        val body = if (filing.form in EdgarForms.WITH_BODY && filing.primaryDocument.isNotBlank()) {
            Bodies.cut(edgar.primaryText(cik, filing.accession, filing.primaryDocument))
        } else ""
        val items = filing.items.split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val title = "${company.name} ${filing.form}" + if (items.isEmpty()) "" else " (Items ${items.joinToString(", ")})"
        val published = filing.acceptedAt ?: filing.filingDate.atStartOfDay(NEW_YORK).toInstant()
        val raw = mapOf("accessionNumber" to filing.accession, "form" to filing.form, "filingDate" to filing.filingDate.toString(),
            "acceptanceDateTime" to filing.acceptedAt?.toString(), "items" to filing.items, "primaryDocument" to filing.primaryDocument, "cik" to cik)
        return Filing(Filing.edgarId(filing.accession), SOURCE, Filing.DISCLOSURE, "en", title, body, listOf(stock), ref, published,
            edgar.viewerUrl(cik, filing.accession, filing.primaryDocument), raw, Filing.hash(title, body))
    }

    companion object {
        const val SOURCE = "EDGAR"
        private val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
    }
}
