package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.math.BigDecimal

/**
 * One current price from KIS. Only fields read from the spec (kis-docs 2026-12-07):
 * domestic `stck_prpr` 현재가, `stck_sdpr` 기준가, `stck_oprc`·`stck_hgpr`·`stck_lwpr`, `acml_vol` (v1_국내주식-008 B51~B63);
 * overseas `last` 현재가, `base` 전일종가, `tvol` 거래량 (v1_해외주식-009 B43~B49). Change and rate are computed from
 * price and base, so the undocumented sign convention of `prdy_vrss` / `diff` does not matter.
 */
data class KisQuote(
    val price: BigDecimal,
    val base: BigDecimal?,
    val open: BigDecimal?,
    val high: BigDecimal?,
    val low: BigDecimal?,
    val volume: BigDecimal?,
)

class KisQuoteClient(private val transport: KisTransport, private val tokens: KisTokenProvider, private val log: KisLog) {
    /** [exchange] is the KIS overseas code (NAS, NYS, AMS); ignored for domestic. */
    fun fetch(environment: InvestEnvironment, credentials: KisCredentials, exchange: String?, symbol: String): KisQuote {
        val endpoint = if (environment.us) KisEndpoint.OVERSEAS_PRICE else KisEndpoint.DOMESTIC_PRICE
        val trId = endpoint.trId(environment) ?: throw KisFailure(KisErrorKind.CONFIGURATION_REQUIRED)
        val token = tokens.accessToken(environment, credentials)
        val query = if (environment.us) {
            mapOf("AUTH" to "", "EXCD" to requireNotNull(exchange) { "exchange is required" }, "SYMB" to symbol)
        } else {
            mapOf("FID_COND_MRKT_DIV_CODE" to "J", "FID_INPUT_ISCD" to symbol)
        }
        log.call(environment, endpoint, "quote.request", "started")
        val reply = transport.exchange(environment, endpoint, mapOf(
            "authorization" to "Bearer $token", "appkey" to credentials.appKey, "appsecret" to credentials.appSecret,
            "tr_id" to trId, "custtype" to "P",
        ), query)
        val json = reply.body
        if (json.text("rt_cd") != "0") {
            val failure = KisFailure(KisErrorKind.BROKER_REJECTED, brokerCode = json.text("msg_cd"))
            log.call(environment, endpoint, "quote.response", "failed", null, failure.kind.name, failure.brokerCode)
            throw failure
        }
        val output = json.get("output")?.takeIf { it.isObject } ?: throw KisFailure(KisErrorKind.INVALID_RESPONSE)
        // An empty price for an unknown symbol comes back as 0 / blank: that is "no such symbol", not a broken source
        // (아키텍처 점검 N-5). A business rejection (rt_cd != 0, may be a rate limit) stays BROKER_REJECTED above.
        val noSymbol = KisFailure(KisErrorKind.INVALID_SYMBOL)
        val quote = if (environment.us) {
            KisQuote(output.number("last") ?: throw noSymbol, output.number("base"), null, null, null, output.number("tvol"))
        } else {
            KisQuote(output.number("stck_prpr") ?: throw noSymbol, output.number("stck_sdpr"),
                output.number("stck_oprc"), output.number("stck_hgpr"), output.number("stck_lwpr"), output.number("acml_vol"))
        }
        if (quote.price.signum() <= 0) throw noSymbol
        log.call(environment, endpoint, "quote.response", "success")
        return quote
    }
}
