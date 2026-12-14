package com.pass.corporateaction.infrastructure.dart

import com.pass.corporateaction.application.port.DartItem
import com.pass.corporateaction.application.port.DartSource
import com.pass.corporateaction.application.port.SourceStop
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

/**
 * DART OpenAPI (https://opendart.fss.or.kr, 공식 개발가이드 DS001): `list.json` 공시검색, `document.xml` 원본파일(ZIP),
 * `corpCode.xml` 고유번호(ZIP). The key goes only into the query of these calls; it is never logged and no URL is logged
 * (an exception's message may hold the URL, so callers log the class only). Status codes as 07 C4: 013 = nothing,
 * 020 = today's limit, 010·011·012·901 = key problem, 800 = maintenance → [SourceStop].
 */
class DartClient(private val rest: RestClient, private val apiKey: String, private val mapper: JsonMapper, private val clock: Clock) : DartSource {
    override val enabled: Boolean = apiKey.isNotBlank()
    private var codes: Pair<LocalDate, Map<String, String>>? = null

    @Synchronized
    override fun corpCodes(): Map<String, String> {
        val today = LocalDate.now(clock)
        codes?.takeIf { it.first == today }?.let { return it.second }
        val xml = DartZip.text(bytes("/api/corpCode.xml", emptyMap()) ?: throw SourceStop("DART_014"))
        val map = LIST.findAll(xml).mapNotNull { m ->
            val stock = field(m.value, "stock_code")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            field(m.value, "corp_code")?.let { stock to it }
        }.toMap()
        codes = today to map
        return map
    }

    override fun list(corpCode: String, from: LocalDate, to: LocalDate): List<DartItem> = buildList {
        var page = 1
        do {
            val body = rest.get().uri { it.path("/api/list.json").queryParam("crtfc_key", apiKey).queryParam("corp_code", corpCode)
                .queryParam("bgn_de", from.format(DAY)).queryParam("end_de", to.format(DAY)).queryParam("pblntf_ty", "I")
                .queryParam("page_no", page).queryParam("page_count", 100).build() }.retrieve().body(String::class.java).orEmpty()
            val tree = mapper.readTree(body)
            val status = tree.get("status")?.asString() ?: "900"
            if (status == "013") return@buildList
            check(status)
            tree.get("list")?.forEach { item ->
                fun text(name: String) = item.get(name)?.asString()
                add(DartItem(text("rcept_no") ?: return@forEach, text("report_nm").orEmpty(), text("stock_code"), text("rm")))
            }
            val pages = tree.get("total_page")?.asInt() ?: 1
            page++
        } while (page <= minOf(pages, MAX_PAGES))
    }

    override fun document(receiptNo: String): String = bytes("/api/document.xml", mapOf("rcept_no" to receiptNo))?.let(DartZip::text).orEmpty()

    /** A ZIP body, or null for 013·014 (no file). Any other status body stops the run. */
    private fun bytes(path: String, query: Map<String, String>): ByteArray? {
        val body = rest.get().uri { b -> b.path(path).queryParam("crtfc_key", apiKey).also { query.forEach { (k, v) -> it.queryParam(k, v) } }.build() }
            .retrieve().body(ByteArray::class.java) ?: return null
        if (body.size > 1 && body[0] == 'P'.code.toByte() && body[1] == 'K'.code.toByte()) return body
        val status = STATUS.find(String(body, Charsets.UTF_8))?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() } ?: "900"
        if (status == "013" || status == "014") return null
        check(status)
        return null
    }

    private fun check(status: String) {
        if (status != "000") throw SourceStop("DART_$status")
    }

    private fun field(block: String, name: String) = Regex("<$name>\\s*([^<]*?)\\s*</$name>").find(block)?.groupValues?.get(1)

    private companion object {
        val DAY: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
        val LIST = Regex("<list>.*?</list>", RegexOption.DOT_MATCHES_ALL)
        val STATUS = Regex("<status>(\\d{3})</status>|\"status\"\\s*:\\s*\"(\\d{3})\"")
        const val MAX_PAGES = 10
    }
}
