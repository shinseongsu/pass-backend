package com.pass.broker.fake.presentation

import com.pass.broker.fake.application.FakeDisclosures
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

/**
 * Fake DART (`/fake-dart/api/...`) and EDGAR (`/fake-edgar/...`) for corporate-action-server in local runs (16단계), plus the
 * control paths that add filings. A DART call without `crtfc_key` answers status 010 like the real one would.
 */
@RestController
class FakeDisclosureController(private val filings: FakeDisclosures) {
    data class DartRequest(val stockCode: String, val reportName: String, val rows: List<List<String>> = emptyList(),
                           val receiptDate: String = "20261214", val corpName: String? = null, val industryCode: String? = null)
    data class EdgarRequest(val ticker: String, val cik: Long, val filingDate: String, val exhibit: String, val form: String = "8-K",
                            val name: String? = null, val sic: String? = null, val sicDescription: String? = null)

    @PostMapping("/internal/v1/admin/fake/disclosures/dart")
    fun addDart(@RequestBody r: DartRequest) = filings.addDart(r.stockCode, r.reportName, r.rows, r.receiptDate, r.corpName, r.industryCode)

    @PostMapping("/internal/v1/admin/fake/disclosures/edgar")
    fun addEdgar(@RequestBody r: EdgarRequest) = filings.addEdgar(r.ticker, r.cik, r.filingDate, r.exhibit, r.form, r.name, r.sic, r.sicDescription)

    @PostMapping("/internal/v1/admin/fake/disclosures/reset")
    fun reset(): ResponseEntity<Any> = filings.reset().let { ResponseEntity.noContent().build() }

    /**
     * With `corp_code` (corporate-action) only that company; without it (insight, 17단계) every filing received between
     * `bgn_de` and `end_de`, newest first, 100 a page.
     */
    @GetMapping("/fake-dart/api/list.json")
    fun list(@RequestParam("crtfc_key", required = false) key: String?, @RequestParam("corp_code", required = false) corpCode: String?,
             @RequestParam("bgn_de", required = false) from: String?, @RequestParam("end_de", required = false) to: String?,
             @RequestParam("page_no", defaultValue = "1") page: Int): Map<String, Any?> {
        if (key.isNullOrBlank()) return mapOf("status" to "010", "message" to "등록되지 않은 키입니다.")
        val items = filings.dart.filter { corpCode == null || filings.corpCode(it.stockCode) == corpCode }
            .filter { (from == null || it.receiptNo.take(8) >= from) && (to == null || it.receiptNo.take(8) <= to) }
            .sortedByDescending { it.receiptNo }
        if (items.isEmpty()) return mapOf("status" to "013", "message" to "조회된 데이타가 없습니다.")
        val pages = (items.size + 99) / 100
        return mapOf("status" to "000", "message" to "정상", "page_no" to page, "page_count" to 100, "total_count" to items.size, "total_page" to pages,
            "list" to items.drop((page - 1) * 100).take(100).map {
                mapOf("corp_cls" to "Y", "corp_name" to (it.corpName ?: "FAKE ${it.stockCode}"), "corp_code" to filings.corpCode(it.stockCode),
                    "stock_code" to it.stockCode, "report_nm" to it.reportName, "rcept_no" to it.receiptNo, "flr_nm" to "FAKE",
                    "rcept_dt" to it.receiptNo.take(8), "rm" to it.remark)
            })
    }

    /** 기업개황 (DS001 company.json): name and 업종코드 of the newest filing that gave them. */
    @GetMapping("/fake-dart/api/company.json")
    fun company(@RequestParam("crtfc_key", required = false) key: String?, @RequestParam("corp_code") corpCode: String): Map<String, Any?> {
        if (key.isNullOrBlank()) return mapOf("status" to "010", "message" to "등록되지 않은 키입니다.")
        val filing = filings.dart.lastOrNull { filings.corpCode(it.stockCode) == corpCode }
            ?: return mapOf("status" to "013", "message" to "조회된 데이타가 없습니다.")
        return mapOf("status" to "000", "message" to "정상", "corp_name" to (filings.dart.lastOrNull { it.stockCode == filing.stockCode && it.corpName != null }
            ?.corpName ?: "FAKE ${filing.stockCode}"), "stock_code" to filing.stockCode, "corp_cls" to "Y",
            "induty_code" to (filings.dart.lastOrNull { it.stockCode == filing.stockCode && it.industryCode != null }?.industryCode ?: "264"))
    }

    /** A stand-in for the DART viewer page, so links of fake filings open something locally. */
    @GetMapping("/fake-dart/viewer", produces = ["text/html;charset=UTF-8"])
    fun viewer(@RequestParam("rcpNo") receiptNo: String): String {
        val filing = filings.dart.firstOrNull { it.receiptNo == receiptNo }
        val title = filing?.reportName ?: "없는 공시"
        return "<html><body><h1>가짜 DART 공시</h1><p>${title.replace("<", "&lt;")}</p><p>접수번호 ${receiptNo.filter(Char::isDigit)}</p></body></html>"
    }

    @GetMapping("/fake-dart/api/corpCode.xml")
    fun corpCodes(): ResponseEntity<ByteArray> = zip(filings.corpCodeZip())

    @GetMapping("/fake-dart/api/document.xml")
    fun document(@RequestParam("rcept_no") receiptNo: String): ResponseEntity<ByteArray> = filings.documentZip(receiptNo)?.let(::zip)
        ?: ResponseEntity.ok().contentType(MediaType.APPLICATION_XML)
            .body("<result><status>014</status><message>파일이 존재하지 않습니다.</message></result>".toByteArray())

    @GetMapping("/fake-edgar/files/company_tickers.json")
    fun tickers() = filings.edgar.distinctBy { it.ticker }.withIndex()
        .associate { (i, e) -> i.toString() to mapOf("cik_str" to e.cik, "ticker" to e.ticker, "title" to "FAKE ${e.ticker}") }

    @GetMapping("/fake-edgar/submissions/CIK{cik}.json")
    fun submissions(@PathVariable cik: String): Map<String, Any?> {
        val rows = filings.edgar.filter { it.cik == cik.toLong() }
        val named = rows.lastOrNull { it.name != null }
        return mapOf("cik" to cik.trimStart('0'), "name" to (named?.name ?: "FAKE ${rows.firstOrNull()?.ticker}"),
            "sic" to rows.lastOrNull { it.sic != null }?.sic, "sicDescription" to rows.lastOrNull { it.sicDescription != null }?.sicDescription,
            "tickers" to rows.map { it.ticker }.distinct(), "filings" to mapOf("recent" to mapOf(
            "accessionNumber" to rows.map { it.accession }, "filingDate" to rows.map { it.filingDate }, "form" to rows.map { it.form },
            "acceptanceDateTime" to rows.map { "${it.filingDate}T21:00:00.000Z" },
            "items" to rows.map { if (it.form.startsWith("8-K")) "8.01,9.01" else "" }, "primaryDocument" to rows.map { "fake8k.htm" })))
    }

    /** The full text `<accession>.txt` (corporate-action) or the primary document `fake8k.htm` (insight). */
    @GetMapping("/fake-edgar/Archives/edgar/data/{cik}/{folder}/{file}")
    fun fullText(@PathVariable cik: String, @PathVariable folder: String, @PathVariable file: String): ResponseEntity<String> {
        val body = if (file.endsWith(".txt")) filings.fullText(file.removeSuffix(".txt")) else filings.primaryDocument(folder)
        val type = if (file.endsWith(".txt")) MediaType.TEXT_PLAIN else MediaType.TEXT_HTML
        return body?.let { ResponseEntity.ok().contentType(type).body(it) } ?: ResponseEntity.notFound().build()
    }

    private fun zip(bytes: ByteArray) = ResponseEntity.ok().contentType(MediaType.APPLICATION_OCTET_STREAM).body(bytes)
}
