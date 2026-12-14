package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import tools.jackson.databind.JsonNode

/** One daily bar as KIS gives it (prices adjusted for splits: 수정주가). [date] is the exchange's own trading day. */
data class KisDailyBar(val date: LocalDate, val open: BigDecimal, val high: BigDecimal, val low: BigDecimal, val close: BigDecimal)

/**
 * Daily bars between two days, oldest first (18단계 백테스트, 07 A15-1). Only fields read from the spec (kis-docs
 * 2026-12-07): 국내 v1_국내주식-016 query `FID_COND_MRKT_DIV_CODE=J`, `FID_INPUT_ISCD`, `FID_INPUT_DATE_1/2`,
 * `FID_PERIOD_DIV_CODE=D`, `FID_ORG_ADJ_PRC=0` (수정주가) → `output2[].stck_bsop_date, stck_oprc, stck_hgpr, stck_lwpr,
 * stck_clpr`; 해외 v1_해외주식-010 query `AUTH=""`, `EXCD`, `SYMB`, `GUBN=0` (일), `BYMD`, `MODP=1` (수정주가 반영; `KEYB` is optional and not sent)
 * → `output2[].xymd, open, high, low, clos`. A call gives at most 100 rows and `tr_cont` paging is not offered, so the end
 * day moves to the day before the oldest row received, at most [maxCalls] times.
 */
class KisBarClient(
    private val transport: KisTransport,
    private val tokens: KisTokenProvider,
    private val log: KisLog,
    private val maxCalls: Int = 5,
) {
    /** [exchange]: the KIS overseas code (NAS, NYS, AMS); ignored for domestic. */
    fun daily(environment: InvestEnvironment, credentials: KisCredentials, exchange: String?, symbol: String, from: LocalDate, to: LocalDate): List<KisDailyBar> {
        val endpoint = if (environment.us) KisEndpoint.OVERSEAS_DAILY_BARS else KisEndpoint.DOMESTIC_DAILY_BARS
        val trId = endpoint.trId(environment) ?: throw KisFailure(KisErrorKind.CONFIGURATION_REQUIRED)
        val bars = sortedMapOf<LocalDate, KisDailyBar>()
        var end = to
        for (call in 1..maxCalls) {
            val query = if (environment.us) {
                mapOf("AUTH" to "", "EXCD" to requireNotNull(exchange) { "exchange is required" }, "SYMB" to symbol, "GUBN" to "0",
                    "BYMD" to DAY.format(end), "MODP" to "1")
            } else {
                mapOf("FID_COND_MRKT_DIV_CODE" to "J", "FID_INPUT_ISCD" to symbol, "FID_INPUT_DATE_1" to DAY.format(from),
                    "FID_INPUT_DATE_2" to DAY.format(end), "FID_PERIOD_DIV_CODE" to "D", "FID_ORG_ADJ_PRC" to "0")
            }
            val rows = page(environment, credentials, endpoint, trId, query, call)
            rows.filter { it.date in from..to }.forEach { bars[it.date] = it }
            val oldest = rows.minOfOrNull { it.date } ?: break
            if (rows.size < PAGE || !oldest.isAfter(from)) break
            end = oldest.minusDays(1)
        }
        return bars.values.toList()
    }

    private fun page(environment: InvestEnvironment, credentials: KisCredentials, endpoint: KisEndpoint, trId: String,
                     query: Map<String, String>, call: Int): List<KisDailyBar> {
        val token = tokens.accessToken(environment, credentials)
        log.call(environment, endpoint, "bars.request", "started", call)
        val reply = transport.exchange(environment, endpoint, mapOf(
            "authorization" to "Bearer $token", "appkey" to credentials.appKey, "appsecret" to credentials.appSecret,
            "tr_id" to trId, "custtype" to "P",
        ), query)
        val json = reply.body
        if (json.text("rt_cd") != "0") {
            val failure = KisFailure(KisErrorKind.BROKER_REJECTED, brokerCode = json.text("msg_cd"))
            log.call(environment, endpoint, "bars.response", "failed", call, failure.kind.name, failure.brokerCode)
            throw failure
        }
        val rows = json.get("output2")?.takeIf { it.isArray } ?: throw KisFailure(KisErrorKind.INVALID_RESPONSE)
        val bars = rows.mapNotNull { if (environment.us) overseas(it) else domestic(it) }
        log.call(environment, endpoint, "bars.response", "success", call)
        return bars
    }

    // A row without a date or a price (KIS pads empty rows; a day without trades has no prices) is not a bar.
    private fun domestic(row: JsonNode): KisDailyBar? = bar(row.text("stck_bsop_date"), row.number("stck_oprc"), row.number("stck_hgpr"),
        row.number("stck_lwpr"), row.number("stck_clpr"))

    private fun overseas(row: JsonNode): KisDailyBar? = bar(row.text("xymd"), row.number("open"), row.number("high"), row.number("low"),
        row.number("clos"))

    private fun bar(date: String, open: BigDecimal?, high: BigDecimal?, low: BigDecimal?, close: BigDecimal?): KisDailyBar? {
        val day = runCatching { LocalDate.parse(date, DAY) }.getOrNull() ?: return null
        if (listOf(open, high, low, close).any { it == null || it.signum() <= 0 }) return null
        return KisDailyBar(day, open!!, high!!, low!!, close!!)
    }

    private companion object {
        const val PAGE = 100
        val DAY: DateTimeFormatter = DateTimeFormatter.BASIC_ISO_DATE
    }
}
