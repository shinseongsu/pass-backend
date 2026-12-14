package com.pass.insight.domain

/**
 * DART OpenAPI status codes (공식 개발가이드 DS001 메시지 설명, 07 C4): 000 정상, 013 없음 (0건, not a failure),
 * 020 요청 제한 초과 (stop today, go on tomorrow from the cursor), 010·011·012·901 키·IP 문제 (no retry, an operator
 * fixes it), 800 점검·900 그 밖 (try again next round).
 */
enum class DartStatus { OK, EMPTY, DAILY_LIMIT, KEY_PROBLEM, RETRY_LATER;

    companion object {
        fun of(code: String?): DartStatus = when (code) {
            "000" -> OK
            "013", "014" -> EMPTY
            "020" -> DAILY_LIMIT
            "010", "011", "012", "901" -> KEY_PROBLEM
            else -> RETRY_LATER
        }
    }
}

/** SEC identifiers (07 C4): CIK with leading zeros to 10 digits, tickers compared as `BRK-B` (dot and dash alike). */
object SecIds {
    fun cik(value: String): String = value.trim().trimStart('0').ifEmpty { "0" }.padStart(10, '0')

    fun ticker(value: String): String = value.trim().uppercase().replace('.', '-').replace('/', '-')
}

/** Filing forms collected from EDGAR (07 C4 대상 서식). Bodies only for current reports: annual and quarterly ones are megabytes. */
object EdgarForms {
    val COLLECTED = setOf("8-K", "8-K/A", "6-K", "10-K", "10-Q", "S-1", "424B4", "DEF 14A", "20-F")
    val WITH_BODY = setOf("8-K", "8-K/A", "6-K")
}

/**
 * DART report names whose original file is large (정기보고서·증권신고서·투자설명서·감사보고서): title and link only (17단계).
 * Everything else (주요사항보고서, 거래소공시, 지분공시 …) keeps the text of `document.xml`.
 */
object DartBodies {
    private val TITLE_ONLY = listOf("사업보고서", "반기보고서", "분기보고서", "증권신고서", "투자설명서", "감사보고서", "연결감사보고서")

    fun wanted(reportName: String): Boolean = TITLE_ONLY.none { reportName.contains(it) }
}
