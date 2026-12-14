package com.pass.corporateaction

import com.sun.net.httpserver.HttpServer
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * One local HTTP server standing in for DART, EDGAR, broker-virtual and instrument (no real server is ever called in tests).
 * Records every apply body and every query DART received.
 */
class FakeSources {
    val applies = CopyOnWriteArrayList<String>()
    val dartQueries = CopyOnWriteArrayList<String>()
    private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
    val url: String get() = "http://127.0.0.1:${server.address.port}"

    init {
        route("/api/corpCode.xml") { zip("<result><list><corp_code>00126380</corp_code><corp_name>삼성전자</corp_name><stock_code>005930</stock_code></list></result>") }
        route("/api/list.json") {
            """{"status":"000","message":"정상","page_no":1,"page_count":100,"total_count":2,"total_page":1,"list":[
              {"corp_code":"00126380","stock_code":"005930","report_nm":"현금ㆍ현물배당결정","rcept_no":"20261201000001","rcept_dt":"20261201","rm":"유"},
              {"corp_code":"00126380","stock_code":"005930","report_nm":"최대주주등소유주식변동신고서","rcept_no":"20261201000002","rcept_dt":"20261201","rm":"유"}]}""".toByteArray()
        }
        route("/api/document.xml") { zip(DIVIDEND_DOC) }
        route("/files/company_tickers.json") { """{"0":{"cik_str":320193,"ticker":"AAPL","title":"Apple Inc."}}""".toByteArray() }
        route("/submissions/CIK0000320193.json") {
            """{"cik":"320193","filings":{"recent":{"accessionNumber":["0000320193-26-000010","0000320193-26-000009"],
              "filingDate":["2026-12-01","2026-11-01"],"form":["8-K","10-Q"],"items":["8.01,9.01",""],"primaryDocument":["a.htm","b.htm"]}}}""".toByteArray()
        }
        route("/Archives/edgar/data/320193/000032019326000010/0000320193-26-000010.txt") { EDGAR_TXT.toByteArray() }
        route("/internal/v1/broker/corporate-actions/held-symbols") { exchange ->
            val market = exchange.requestURI.query.substringAfter("market=")
            """{"market":"$market","symbols":["${if (market == "DOMESTIC") "005930" else "AAPL"}"]}""".toByteArray()
        }
        route("/internal/v1/broker/corporate-actions/apply") { exchange ->
            val body = exchange.requestBody.readAllBytes().decodeToString()
            applies += body
            val id = Regex("\"actionId\":\"([^\"]+)\"").find(body)!!.groupValues[1]
            val step = Regex("\"step\":\"([^\"]+)\"").find(body)!!.groupValues[1]
            """{"actionId":"$id","step":"$step","accounts":2,"applied":2,"already":0,"skipped":0}""".toByteArray()
        }
        route("/internal/v1/calendar/days") { """{"days":[]}""".toByteArray() }
        server.start()
    }

    private fun route(path: String, answer: (com.sun.net.httpserver.HttpExchange) -> ByteArray) {
        server.createContext(path) { exchange ->
            if (path.startsWith("/api/")) dartQueries += exchange.requestURI.rawQuery.orEmpty()
            val bytes = answer(exchange)
            exchange.responseHeaders.add("Content-Type", if (path.endsWith(".json") || path.startsWith("/internal")) "application/json" else "application/octet-stream")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
        }
    }

    fun stop() = server.stop(0)

    private fun zip(xml: String): ByteArray = ByteArrayOutputStream().also { out ->
        ZipOutputStream(out).use { it.putNextEntry(ZipEntry("doc.xml")); it.write(xml.toByteArray()); it.closeEntry() }
    }.toByteArray()

    companion object {
        val DIVIDEND_DOC = """<?xml version="1.0" encoding="utf-8"?><DOCUMENT><BODY><TABLE>
            <TR><TD>2. 배당종류</TD><TD>현금배당</TD></TR>
            <TR><TD>3. 1주당 배당금(원)</TD><TD>보통주식</TD><TE>361</TE></TR>
            <TR><TD>5. 배당기준일</TD><TE>2026-12-10</TE></TR>
            <TR><TD>6. 배당금지급 예정일자</TD><TE>2026-12-11</TE></TR></TABLE></BODY></DOCUMENT>"""
        val EDGAR_TXT = "<SEC-DOCUMENT><DOCUMENT>\n<TYPE>8-K\n<TEXT>cover</TEXT>\n</DOCUMENT><DOCUMENT>\n<TYPE>EX-99.1\n<TEXT><html><p>" +
            "Apple announced a 4-for-1 stock split. Shares will begin trading on a split-adjusted basis on December 7, 2026.</p>" +
            "<p>The Board declared a cash dividend of &#36;0.26 per share, payable on December 10, 2026 to shareholders of record as of " +
            "the close of business on December 8, 2026.</p></html></TEXT>\n</DOCUMENT></SEC-DOCUMENT>"
    }
}
