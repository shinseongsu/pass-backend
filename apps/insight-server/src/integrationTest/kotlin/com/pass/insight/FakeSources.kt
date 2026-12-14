package com.pass.insight

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One local HTTP server standing in for DART, EDGAR and instrument-server (no real server is called in tests). Shapes follow
 * the official answer tables (DART DS001 list.json·company.json·document.xml·corpCode.xml; SEC submissions). [dartStatus]
 * and [edgarStatus] make the next answers fail like the real ones (DART 020, EDGAR 403).
 */
class FakeSources {
    val dartQueries = CopyOnWriteArrayList<String>()
    val documents = CopyOnWriteArrayList<String>()
    @Volatile var dartStatus = "000"
    @Volatile var edgarStatus = 200
    /** Filing days follow today (Seoul), so rankings over the last 7 days keep working. */
    val today: java.time.LocalDate = java.time.LocalDate.now(java.time.ZoneId.of("Asia/Seoul"))
    val day: String = today.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
    val yesterday: String = today.minusDays(1).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url: String get() = "http://127.0.0.1:${server.address.port}"

    init {
        route("/api/corpCode.xml") {
            zip("<result>" + listOf("00126380" to "005930", "00164779" to "000660").joinToString("") { (corp, stock) ->
                "<list><corp_code>$corp</corp_code><corp_name>회사</corp_name><stock_code>$stock</stock_code></list>"
            } + "</result>")
        }
        route("/api/list.json") { exchange ->
            dartQueries += exchange.requestURI.rawQuery.orEmpty()
            if (dartStatus != "000") return@route """{"status":"$dartStatus","message":"제한"}""".toByteArray()
            """{"status":"000","message":"정상","page_no":1,"page_count":100,"total_count":4,"total_page":1,"list":[
              ${item("${day}000004", "00126380", "삼성전자", "005930", "현금ㆍ현물배당결정")},
              ${item("${day}000003", "00999999", "비상장", "", "증권발행실적보고서")},
              ${item("${yesterday}000002", "00164779", "SK하이닉스", "000660", "주요사항보고서(자기주식취득결정)")},
              ${item("${yesterday}000001", "00126380", "삼성전자", "005930", "사업보고서 (2026.09)")}]}""".toByteArray()
        }
        route("/api/company.json") { exchange ->
            val code = exchange.requestURI.rawQuery.substringAfter("corp_code=").take(8)
            val name = if (code == "00126380") "삼성전자(주)" else "에스케이하이닉스(주)"
            """{"status":"000","message":"정상","corp_name":"$name","stock_code":"","induty_code":"264"}""".toByteArray()
        }
        route("/api/document.xml") { exchange ->
            val no = exchange.requestURI.rawQuery.substringAfter("rcept_no=").take(14)
            documents += no
            if (no.endsWith("000002")) zip("<DOCUMENT><BODY><P>자기주식 취득 결정. 취득예정주식 1,000주.</P></BODY></DOCUMENT>")
            else zip("<DOCUMENT><BODY><P>1주당 배당금 361원. 배당기준일 2026-12-31.</P><TABLE><TR><TD>시가배당률</TD><TD>0.5%</TD></TR></TABLE></BODY></DOCUMENT>")
        }
        route("/files/company_tickers.json") { """{"0":{"cik_str":320193,"ticker":"AAPL","title":"Apple Inc."}}""".toByteArray() }
        route("/submissions/CIK0000320193.json") {
            """{"cik":"320193","name":"Apple Inc.","sic":"3571","sicDescription":"Electronic Computers","tickers":["AAPL"],
              "filings":{"recent":{"accessionNumber":["0000320193-26-000010","0000320193-26-000009","0000320193-25-000001"],
              "filingDate":["${today.minusDays(4)}","${today.minusDays(13)}","${today.minusDays(400)}"],
              "acceptanceDateTime":["${today.minusDays(4)}T21:05:00.000Z","${today.minusDays(13)}T20:00:00.000Z",""],
              "form":["8-K","10-Q","8-K"],"items":["5.03,9.01","",""],"primaryDocument":["aapl-8k.htm","aapl-10q.htm","old.htm"]}}}""".toByteArray()
        }
        route("/Archives/edgar/data/320193/000032019326000010/aapl-8k.htm") {
            "<html><body><p>Apple announced a four-for-one stock split of its common stock.</p></body></html>".toByteArray()
        }
        route("/internal/v1/instruments/listed") { exchange ->
            val market = exchange.requestURI.query.substringAfter("market=")
            val rows = if (market == "DOMESTIC") listOf(Triple("KRX", "005930", "삼성전자"), Triple("KRX", "000660", "SK하이닉스"))
            else listOf(Triple("NASD", "AAPL", "애플"))
            ("""{"instruments":[""" + rows.joinToString(",") { (ex, symbol, name) ->
                """{"instrumentId":1,"market":"$market","exchange":"$ex","symbol":"$symbol","stdCode":null,"nameKo":"$name","nameEn":null,
                "type":"STOCK","currency":"KRW","buyUnitQty":null,"sellUnitQty":null,"listed":true,"tradingHalted":false,"delistedOn":null,
                "warning":false,"cautions":[]}"""
            } + "]}").toByteArray()
        }
        server.start()
    }

    private fun item(no: String, corp: String, name: String, stock: String, report: String) =
        """{"corp_cls":"Y","corp_name":"$name","corp_code":"$corp","stock_code":"$stock","report_nm":"$report","rcept_no":"$no",
           "flr_nm":"$name","rcept_dt":"${no.take(8)}","rm":"유"}"""

    private fun route(path: String, answer: (HttpExchange) -> ByteArray) {
        server.createContext(path) { exchange ->
            val edgar = path.startsWith("/files") || path.startsWith("/submissions") || path.startsWith("/Archives")
            val status = if (edgar) edgarStatus else 200
            val bytes = if (status == 200) answer(exchange) else ByteArray(0)
            exchange.responseHeaders.add("Content-Type", if (path.endsWith(".xml")) "application/octet-stream" else "application/json")
            exchange.sendResponseHeaders(status, if (bytes.isEmpty()) -1 else bytes.size.toLong())
            exchange.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
        }
    }

    fun stop() = server.stop(0)

    private fun zip(xml: String): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry("doc.xml")); it.write(xml.toByteArray()); it.closeEntry() }
    }.toByteArray()
}
