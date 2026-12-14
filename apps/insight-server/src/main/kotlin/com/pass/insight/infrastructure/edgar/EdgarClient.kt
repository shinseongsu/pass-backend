package com.pass.insight.infrastructure.edgar

import com.pass.insight.application.port.EdgarCompany
import com.pass.insight.application.port.EdgarFiling
import com.pass.insight.application.port.EdgarSource
import com.pass.insight.application.port.SourceStop
import com.pass.insight.domain.PlainText
import com.pass.insight.domain.SecIds
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/**
 * SEC EDGAR (07 C4, https://www.sec.gov/search-filings/edgar-application-programming-interfaces): every request carries the
 * declared User-Agent (name and contact mail, set by the user) and waits [minInterval] after the last one (5 a second, half
 * of the SEC's 10). `company_tickers.json` → CIK; `submissions/CIK##########.json` → `name`, `sic`, `sicDescription` and
 * `filings.recent` (`accessionNumber`, `form`, `filingDate`, `acceptanceDateTime`, `items`, `primaryDocument`); the primary
 * document under `Archives/edgar/data/<CIK>/<accession without dashes>/`. 403 stops EDGAR for the day, 429 for this run.
 */
class EdgarClient(
    private val www: RestClient,
    private val data: RestClient,
    private val wwwBase: String,
    private val mapper: JsonMapper,
    override val enabled: Boolean,
    private val minInterval: Duration,
    private val clock: Clock,
) : EdgarSource {
    private var last = 0L
    private var tickers: Pair<LocalDate, Map<String, String>>? = null

    @Synchronized
    override fun ciks(): Map<String, String> {
        val today = LocalDate.now(clock)
        tickers?.takeIf { it.first == today }?.let { return it.second }
        val tree = mapper.readTree(get(www, "/files/company_tickers.json").ifBlank { "{}" })
        val map = buildMap { tree.forEach { row -> put(SecIds.ticker(row.get("ticker").asString()), SecIds.cik(row.get("cik_str").asString())) } }
        tickers = today to map
        return map
    }

    override fun submissions(cik: String): EdgarCompany? {
        val body = get(data, "/submissions/CIK${SecIds.cik(cik)}.json").ifBlank { return null }
        val tree = mapper.readTree(body)
        val recent = tree.get("filings")?.get("recent")
        fun column(name: String) = recent?.get(name)?.let { node -> (0 until node.size()).map { node[it].asString().orEmpty() } }.orEmpty()
        val forms = column("form")
        val numbers = column("accessionNumber")
        val dates = column("filingDate")
        val accepted = column("acceptanceDateTime")
        val items = column("items")
        val documents = column("primaryDocument")
        val filings = forms.indices.mapNotNull { i ->
            val date = dates.getOrNull(i)?.let { runCatching { LocalDate.parse(it) }.getOrNull() } ?: return@mapNotNull null
            EdgarFiling(numbers.getOrNull(i) ?: return@mapNotNull null, forms[i], date,
                accepted.getOrNull(i)?.let { runCatching { Instant.parse(it) }.getOrNull() }, items.getOrNull(i).orEmpty(), documents.getOrNull(i).orEmpty())
        }
        fun text(name: String) = tree.get(name)?.asString()?.trim()?.takeIf { it.isNotEmpty() }
        return EdgarCompany(SecIds.cik(cik), text("name") ?: cik, text("sic"), text("sicDescription"), filings)
    }

    override fun primaryText(cik: String, accession: String, primaryDocument: String): String =
        PlainText.of(get(www, path(cik, accession, primaryDocument)))

    override fun viewerUrl(cik: String, accession: String, primaryDocument: String): String = wwwBase.trimEnd('/') + path(cik, accession, primaryDocument)

    private fun path(cik: String, accession: String, document: String) =
        "/Archives/edgar/data/${cik.trimStart('0')}/${accession.replace("-", "")}/$document"

    @Synchronized
    private fun pace() {
        val wait = last + minInterval.toMillis() - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
        last = System.currentTimeMillis()
    }

    private fun get(client: RestClient, path: String): String {
        pace()
        return try { client.get().uri(path).retrieve().body(String::class.java).orEmpty() } catch (failure: HttpClientErrorException) {
            when (failure.statusCode.value()) {
                403 -> throw SourceStop("EDGAR_403", untilTomorrow = true)
                429 -> throw SourceStop("EDGAR_429")
                404 -> ""
                else -> throw failure
            }
        }
    }
}
