package com.pass.insight.domain

import java.time.Instant

/** A listed stock: market (DOMESTIC, OVERSEAS) and symbol as instrument-server writes them. */
data class StockRef(val market: String, val symbol: String) {
    /** Graph and cache key, `DOMESTIC:005930` (a function, so it is not written into JSON). */
    fun key(): String = "$market:$symbol"
}

/** The company behind a filing: DART `corp_code` (8 digits) or SEC CIK (10 digits), with the sector when known. */
data class CompanyRef(val key: String, val name: String, val sectorCode: String? = null, val sectorName: String? = null)

/**
 * One collected filing (07 C4 Mongo `raw_docs`). [docId] = `DART:<rcept_no>` or `EDGAR:<accessionNumber>`, so the same
 * filing is stored once. [body] is plain text (may be empty: big reports keep the title and link only). [url] is the
 * source's own viewer, shown with the source name (출처 표시).
 */
data class Filing(
    val docId: String,
    val source: String,
    val kind: String,
    val lang: String,
    val title: String,
    val body: String,
    val symbols: List<StockRef>,
    val company: CompanyRef?,
    val publishedAt: Instant,
    val url: String,
    val raw: Map<String, String?>,
    val contentHash: String,
) {
    companion object {
        const val DISCLOSURE = "DISCLOSURE"

        fun dartId(receiptNo: String) = "DART:$receiptNo"

        fun edgarId(accession: String) = "EDGAR:$accession"

        /** sha-256 of title and body: the same text from two sources shares the hash (07 C4). */
        fun hash(title: String, body: String): String = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$title\n$body".toByteArray()).joinToString("") { "%02x".format(it) }
    }
}

/** Body text kept per filing: long annual reports stay searchable by their first part (07 C4, 17단계). */
object Bodies {
    const val MAX_CHARS = 60_000

    fun cut(text: String): String = if (text.length <= MAX_CHARS) text else text.substring(0, MAX_CHARS)
}
