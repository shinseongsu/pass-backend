package com.pass.client.kis

import com.pass.core.InvestEnvironment

/**
 * The only KIS operations this project may call. Checked against the 2026-12-07 KIS spec workbook:
 * 접근토큰발급(P) 인증-001 B9:B12, 주식잔고조회 v1_국내주식-006 B5:B12, 해외주식 잔고 v1_해외주식-006 B5:B12.
 * 주식현재가 시세 v1_국내주식-008, 해외주식 현재체결가 v1_해외주식-009, 웹소켓 접속키 실시간-000 (stage 7), 기간별시세 v1_국내주식-016·
 * v1_해외주식-010 (stage 18). No order endpoints.
 */
enum class KisEndpoint(val method: String, val path: String, val apiId: String, private val liveTrId: String?, private val paperTrId: String?) {
    TOKEN("POST", "/oauth2/tokenP", "인증-001", null, null),
    // 실시간 (웹소켓) 접속키 발급 실시간-000 B9:B12: HTTPS POST, body grant_type·appkey·secretkey (B18:B20).
    APPROVAL("POST", "/oauth2/Approval", "실시간-000", null, null),
    DOMESTIC_BALANCE("GET", "/uapi/domestic-stock/v1/trading/inquire-balance", "v1_국내주식-006", "TTTC8434R", "VTTC8434R"),
    OVERSEAS_BALANCE("GET", "/uapi/overseas-stock/v1/trading/inquire-balance", "v1_해외주식-006", "TTTS3012R", "VTTS3012R"),
    // 주식현재가 시세 v1_국내주식-008 B5:B12 and 해외주식 현재체결가 v1_해외주식-009 B5:B12: same TR ID for live and paper.
    DOMESTIC_PRICE("GET", "/uapi/domestic-stock/v1/quotations/inquire-price", "v1_국내주식-008", "FHKST01010100", "FHKST01010100"),
    OVERSEAS_PRICE("GET", "/uapi/overseas-price/v1/quotations/price", "v1_해외주식-009", "HHDFS00000300", "HHDFS00000300"),
    // 국내주식기간별시세(일_주_월_년) v1_국내주식-016 B5:B12 and 해외주식 기간별시세 v1_해외주식-010 B5:B12: same TR ID for
    // live and paper, at most 100 rows a call, `tr_cont` 다음조회 불가 (18단계 백테스트, 07 A15-1).
    DOMESTIC_DAILY_BARS("GET", "/uapi/domestic-stock/v1/quotations/inquire-daily-itemchartprice", "v1_국내주식-016", "FHKST03010100", "FHKST03010100"),
    OVERSEAS_DAILY_BARS("GET", "/uapi/overseas-price/v1/quotations/dailyprice", "v1_해외주식-010", "HHDFS76240000", "HHDFS76240000"),
    ;

    fun trId(environment: InvestEnvironment): String? = if (environment.live) liveTrId else paperTrId

    companion object {
        fun balance(environment: InvestEnvironment): KisEndpoint = if (environment.us) OVERSEAS_BALANCE else DOMESTIC_BALANCE
    }
}

/**
 * KIS REST domains. Live calls are disabled in this project (06-증권사-연결.md 6-12, default off), so only the paper
 * domain is ever returned. [paperOverride] points paper calls at broker-fake-server; the server only allows that in dev/test.
 */
class KisBaseUrls(paperOverride: String? = null) {
    val paper: String = paperOverride?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: PAPER
    val overridden: Boolean get() = paper != PAPER

    fun forEnvironment(environment: InvestEnvironment): String {
        if (!environment.brokerPaper) throw KisFailure(KisErrorKind.CONFIGURATION_REQUIRED)
        return paper
    }

    companion object {
        const val LIVE = "https://openapi.koreainvestment.com:9443"
        const val PAPER = "https://openapivts.koreainvestment.com:29443"
    }
}

/**
 * KIS WebSocket address (실시간-003 B10:B11: paper `ws://ops.koreainvestment.com:31000`). The path `/tryitout` is what
 * KIS's official samples connect to (open-trading-api `examples_user/kis_auth.py` `KISWebSocket(api_url="/tryitout")`,
 * checked 2026-12-09); the spec workbook only shows `/tryitout/H0STCNT0`. Live is never returned (6-12, off).
 * [paperOverride] points at broker-fake-server and is accepted only in dev/test, like [KisBaseUrls].
 */
class KisWebSocketUrls(paperOverride: String? = null) {
    val paper: String = paperOverride?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() } ?: PAPER
    val overridden: Boolean get() = paper != PAPER

    fun forEnvironment(environment: InvestEnvironment): String {
        if (!environment.brokerPaper) throw KisFailure(KisErrorKind.CONFIGURATION_REQUIRED)
        return paper
    }

    companion object {
        const val PAPER = "ws://ops.koreainvestment.com:31000/tryitout"
    }
}
