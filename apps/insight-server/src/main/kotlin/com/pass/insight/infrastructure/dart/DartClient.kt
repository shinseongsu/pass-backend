package com.pass.insight.infrastructure.dart

import com.pass.insight.application.port.DartCompany
import com.pass.insight.application.port.DartItem
import com.pass.insight.application.port.DartPage
import com.pass.insight.application.port.DartSource
import com.pass.insight.application.port.SourceStop
import com.pass.insight.domain.DartStatus
import com.pass.insight.domain.PlainText
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.springframework.web.client.RestClient
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * DART OpenAPI (공식 개발가이드 DS001): `list.json` 공시검색 (corp_code 없이: 기간 3개월 이내, page_count 최대 100,
 * 정렬 기본 접수일자 내림차순), `company.json` 기업개황 (corp_name·induty_code), `document.xml` 원본파일, `corpCode.xml`
 * 고유번호. Only fields of the guide's answer tables are read. The key goes only into the query; no URL is logged (an
 * exception message may hold it, so callers log the class only). Status codes as 07 C4 ([DartStatus]).
 */
class DartClient(
    private val rest: RestClient,
    private val apiKey: String,
    private val viewerBase: String,
    private val mapper: JsonMapper,
    private val clock: Clock,
) : DartSource {
    override val enabled: Boolean = apiKey.isNotBlank()
    private var codes: Pair<LocalDate, Map<String, String>>? = null

    @Synchronized
    override fun corpCodes(): Map<String, String> {
        val today = LocalDate.now(clock)
        codes?.takeIf { it.first == today }?.let { return it.second }
        val xml = DartZip.text(bytes("/api/corpCode.xml", emptyMap()) ?: return emptyMap())
        val map = LIST.findAll(xml).mapNotNull { m ->
            val stock = field(m.value, "stock_code")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            field(m.value, "corp_code")?.let { stock to it }
        }.toMap()
        codes = today to map
        return map
    }

    override fun page(from: LocalDate, to: LocalDate, page: Int): DartPage {
        val body = rest.get().uri { it.path("/api/list.json").queryParam("crtfc_key", apiKey).queryParam("bgn_de", from.format(DAY))
            .queryParam("end_de", to.format(DAY)).queryParam("page_no", page).queryParam("page_count", 100).build() }
            .retrieve().body(String::class.java).orEmpty()
        val tree = mapper.readTree(body)
        if (check(tree.get("status")?.asString()) == DartStatus.EMPTY) return DartPage(emptyList(), 0)
        val items = tree.get("list")?.mapNotNull { item ->
            fun text(name: String) = item.get(name)?.asString()?.trim()?.takeIf { it.isNotEmpty() }
            DartItem(text("rcept_no") ?: return@mapNotNull null, text("corp_code"), text("corp_name").orEmpty(), text("stock_code"),
                text("report_nm").orEmpty(), text("flr_nm"), text("rcept_dt") ?: return@mapNotNull null, text("rm"))
        }.orEmpty()
        return DartPage(items, tree.get("total_page")?.asInt() ?: 1)
    }

    override fun company(corpCode: String): DartCompany? {
        val body = rest.get().uri { it.path("/api/company.json").queryParam("crtfc_key", apiKey).queryParam("corp_code", corpCode).build() }
            .retrieve().body(String::class.java).orEmpty()
        val tree: JsonNode = mapper.readTree(body)
        if (check(tree.get("status")?.asString()) == DartStatus.EMPTY) return null
        val name = tree.get("corp_name")?.asString()?.trim().orEmpty()
        return DartCompany(corpCode, name, tree.get("induty_code")?.asString()?.trim()?.takeIf { it.isNotEmpty() })
    }

    override fun document(receiptNo: String): String =
        bytes("/api/document.xml", mapOf("rcept_no" to receiptNo))?.let { PlainText.of(DartZip.text(it)) }.orEmpty()

    override fun viewerUrl(receiptNo: String): String = "$viewerBase$receiptNo"

    /** A ZIP body, or null for 013·014 (no file). Any other status stops the run. */
    private fun bytes(path: String, query: Map<String, String>): ByteArray? {
        val body = rest.get().uri { b -> b.path(path).queryParam("crtfc_key", apiKey).also { query.forEach { (k, v) -> it.queryParam(k, v) } }.build() }
            .retrieve().body(ByteArray::class.java) ?: return null
        if (body.size > 1 && body[0] == 'P'.code.toByte() && body[1] == 'K'.code.toByte()) return body
        val status = STATUS.find(String(body, Charsets.UTF_8))?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: "900"
        check(status)
        return null
    }

    private fun check(code: String?): DartStatus = when (val status = DartStatus.of(code)) {
        DartStatus.OK, DartStatus.EMPTY -> status
        DartStatus.DAILY_LIMIT, DartStatus.KEY_PROBLEM -> throw SourceStop("DART_$code", untilTomorrow = true)
        DartStatus.RETRY_LATER -> throw SourceStop("DART_${code ?: "900"}")
    }

    private fun field(block: String, name: String) = Regex("<$name>\\s*([^<]*?)\\s*</$name>").find(block)?.groupValues?.get(1)

    private companion object {
        val DAY: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val LIST = Regex("<list>.*?</list>", RegexOption.DOT_MATCHES_ALL)
        val STATUS = Regex("<status>(\\d{3})</status>|\"status\"\\s*:\\s*\"(\\d{3})\"")
    }
}
