package com.pass.broker.fake.application

import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.springframework.stereotype.Component

/**
 * Made-up filings for local runs of corporate-action-server (16단계) and insight-server (17단계): DART 거래소공시 (현금ㆍ현물배당결정·주식분할결정·주식병합결정)
 * and EDGAR 8-K exhibits. Shapes follow the official pages (DART DS001 list.json·document.xml·corpCode.xml, SEC submissions
 * and full-text `.txt`); the document tables are this fake's own simple version. Memory only, development only.
 */
@Component
class FakeDisclosures {
    data class Dart(val receiptNo: String, val stockCode: String, val reportName: String, val rows: List<List<String>>, val remark: String,
                    val corpName: String? = null, val industryCode: String? = null)
    data class Edgar(val ticker: String, val cik: Long, val accession: String, val filingDate: String, val exhibit: String, val form: String = "8-K",
                     val name: String? = null, val sic: String? = null, val sicDescription: String? = null)

    val dart = CopyOnWriteArrayList<Dart>()
    val edgar = CopyOnWriteArrayList<Edgar>()
    private val seq = AtomicLong(1)

    fun addDart(stockCode: String, reportName: String, rows: List<List<String>>, receiptDate: String, corpName: String? = null,
                industryCode: String? = null): Dart =
        Dart("$receiptDate${"%06d".format(seq.getAndIncrement())}", stockCode, reportName, rows, "유", corpName, industryCode).also(dart::add)

    fun addEdgar(ticker: String, cik: Long, filingDate: String, exhibit: String, form: String = "8-K", name: String? = null, sic: String? = null,
                 sicDescription: String? = null): Edgar {
        val accession = "%010d-%02d-%06d".format(cik, filingDate.substring(2, 4).toInt(), seq.getAndIncrement())
        return Edgar(ticker.uppercase(), cik, accession, filingDate, exhibit, form, name, sic, sicDescription).also(edgar::add)
    }

    /** 17단계 insight: the primary document of a filing (`fake8k.htm`), the exhibit text as HTML. */
    fun primaryDocument(folder: String): String? = edgar.firstOrNull { it.accession.replace("-", "") == folder }?.let {
        "<html><body><p>${escape(it.exhibit)}</p></body></html>"
    }

    fun reset() { dart.clear(); edgar.clear() }

    /** corp_code = "9" + the stock code + "0" (8 digits): stable and obviously fake. */
    fun corpCode(stockCode: String) = "9${stockCode}0"

    fun corpCodeZip(): ByteArray = zip("CORPCODE.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?><result>" +
        dart.map { it.stockCode }.distinct().joinToString("") {
            "<list><corp_code>${corpCode(it)}</corp_code><corp_name>FAKE $it</corp_name><stock_code>$it</stock_code><modify_date>20261201</modify_date></list>"
        } + "</result>")

    fun documentZip(receiptNo: String): ByteArray? = dart.firstOrNull { it.receiptNo == receiptNo }?.let { d ->
        zip("$receiptNo.xml", "<?xml version=\"1.0\" encoding=\"utf-8\"?><DOCUMENT><BODY><TABLE>" +
            d.rows.joinToString("") { row -> "<TR>" + row.joinToString("") { "<TD>${escape(it)}</TD>" } + "</TR>" } + "</TABLE></BODY></DOCUMENT>")
    }

    fun fullText(accession: String): String? = edgar.firstOrNull { it.accession == accession }?.let {
        "<SEC-DOCUMENT>\n<DOCUMENT>\n<TYPE>8-K\n<TEXT>cover</TEXT>\n</DOCUMENT>\n<DOCUMENT>\n<TYPE>EX-99.1\n<TEXT><html><p>${escape(it.exhibit)}</p>" +
            "</html></TEXT>\n</DOCUMENT>\n</SEC-DOCUMENT>"
    }

    private fun escape(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private fun zip(name: String, xml: String): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry(name)); it.write(xml.toByteArray()); it.closeEntry() }
    }.toByteArray()
}
