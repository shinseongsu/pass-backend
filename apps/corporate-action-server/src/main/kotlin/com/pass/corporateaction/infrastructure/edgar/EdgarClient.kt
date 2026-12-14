package com.pass.corporateaction.infrastructure.edgar

import com.pass.corporateaction.application.port.EdgarFiling
import com.pass.corporateaction.application.port.EdgarSource
import com.pass.corporateaction.application.port.SourceStop
import com.pass.corporateaction.domain.FilingText
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/**
 * SEC EDGAR (https://www.sec.gov/search-filings/edgar-search-assistance/accessing-edgar-data): every request carries the
 * declared User-Agent (name and contact mail, set by the user) and waits [minInterval] after the last one (5 a second, half of
 * the SEC's 10, the other half is insight's). `company_tickers.json` → CIK, `data.sec.gov/submissions/CIK##########.json` →
 * recent 8-Ks, the filing's full text `Archives/edgar/data/<CIK>/<accession without dashes>/<accession>.txt` → the
 * `<TYPE>EX-99.1` document. 403 or 429 stops the run.
 */
class EdgarClient(
    private val www: RestClient,
    private val data: RestClient,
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
        val tree = mapper.readTree(get(www, "/files/company_tickers.json"))
        val map = buildMap { tree.forEach { row -> put(row.get("ticker").asString().uppercase(), row.get("cik_str").asLong().toString().padStart(10, '0')) } }
        tickers = today to map
        return map
    }

    override fun eightKs(cik: String, since: LocalDate): List<EdgarFiling> {
        val body = get(data, "/submissions/CIK$cik.json").ifBlank { return emptyList() }
        val recent = mapper.readTree(body).get("filings")?.get("recent") ?: return emptyList()
        fun column(name: String) = recent.get(name)?.let { node -> (0 until node.size()).map { node[it].asString() } }.orEmpty()
        val forms = column("form")
        val numbers = column("accessionNumber")
        val dates = column("filingDate")
        val items = column("items")
        return forms.indices.filter { forms[it] == "8-K" }.mapNotNull { i ->
            val date = dates.getOrNull(i)?.let(LocalDate::parse) ?: return@mapNotNull null
            if (date.isBefore(since)) null else EdgarFiling(numbers[i], date, items.getOrNull(i).orEmpty())
        }
    }

    override fun exhibit991(cik: String, accession: String): String? {
        val folder = accession.replace("-", "")
        val full = get(www, "/Archives/edgar/data/${cik.trimStart('0')}/$folder/$accession.txt")
        val document = full.split("<DOCUMENT>").firstOrNull { Regex("<TYPE>EX-99\\.1\\b").containsMatchIn(it) } ?: return null
        return FilingText.text(document.substringAfter("<TEXT>").substringBefore("</TEXT>"))
    }

    @Synchronized
    private fun pace() {
        val wait = last + minInterval.toMillis() - System.currentTimeMillis()
        if (wait > 0) Thread.sleep(wait)
        last = System.currentTimeMillis()
    }

    private fun get(client: RestClient, path: String): String {
        pace()
        return try { client.get().uri(path).retrieve().body(String::class.java).orEmpty() } catch (failure: HttpClientErrorException) {
            if (failure.statusCode.value() == 403 || failure.statusCode.value() == 429) throw SourceStop("EDGAR_${failure.statusCode.value()}")
            if (failure.statusCode.value() == 404) "" else throw failure
        }
    }
}
