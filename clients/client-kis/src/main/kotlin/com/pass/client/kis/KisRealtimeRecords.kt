package com.pass.client.kis

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** One domestic trade (H0STCNT0 record). [change] and [changeRate] are signed by PRDY_VRSS_SIGN. */
data class KisTradeTick(
    val symbol: String,
    val price: BigDecimal,
    val change: BigDecimal?,
    val changeRate: BigDecimal?,
    val open: BigDecimal?,
    val high: BigDecimal?,
    val low: BigDecimal?,
    val tradeVolume: BigDecimal?,
    val accumulatedVolume: BigDecimal?,
    val tradeAmount: BigDecimal?,
    val tradedAt: Instant,
)

data class KisPriceLevel(val price: BigDecimal, val quantity: BigDecimal)

/** One domestic order book (H0STASP0 record), best level first. */
data class KisOrderBook(val symbol: String, val asks: List<KisPriceLevel>, val bids: List<KisPriceLevel>, val bookedAt: Instant)

/** Typed values from realtime records. Returns null when a required field is missing, so the record is dropped. */
object KisRealtimeRecords {
    private val seoul: ZoneId = ZoneId.of("Asia/Seoul")
    private val date = DateTimeFormatter.ofPattern("yyyyMMdd")
    private val time = DateTimeFormatter.ofPattern("HHmmss")

    fun trade(record: Map<String, String>): KisTradeTick? {
        val symbol = record["MKSC_SHRN_ISCD"].orEmpty().trim()
        val price = number(record, "STCK_PRPR")?.takeIf { it.signum() > 0 } ?: return null
        // B57 BSOP_DATE 영업 일자 + B25 STCK_CNTG_HOUR 주식 체결 시간, Korean exchange time.
        val day = runCatching { LocalDate.parse(record["BSOP_DATE"].orEmpty(), date) }.getOrNull() ?: return null
        val at = clock(record["STCK_CNTG_HOUR"]) ?: return null
        if (symbol.isEmpty()) return null
        // B27 PRDY_VRSS_SIGN: 1 상한, 2 상승, 3 보합, 4 하한, 5 하락. The sign comes from it, not from the number's own sign.
        val sign = when (record["PRDY_VRSS_SIGN"]?.trim()) { "1", "2" -> 1; "3" -> 0; "4", "5" -> -1; else -> null }
        fun signed(key: String) = sign?.let { s -> number(record, key)?.abs()?.let { if (s == 0) BigDecimal.ZERO else if (s > 0) it else it.negate() } }
        return KisTradeTick(symbol, price, signed("PRDY_VRSS"), signed("PRDY_CTRT"), number(record, "STCK_OPRC"),
            number(record, "STCK_HGPR"), number(record, "STCK_LWPR"), number(record, "CNTG_VOL"), number(record, "ACML_VOL"),
            number(record, "ACML_TR_PBMN"), day.atTime(at).atZone(seoul).toInstant())
    }

    /** H0STASP0 has a time (BSOP_HOUR) but no date; [today] is the Korean date the frame arrived. */
    fun orderBook(record: Map<String, String>, today: LocalDate): KisOrderBook? {
        val symbol = record["MKSC_SHRN_ISCD"].orEmpty().trim()
        val at = clock(record["BSOP_HOUR"]) ?: return null
        if (symbol.isEmpty()) return null
        fun levels(price: String, quantity: String) = (1..10).mapNotNull { n ->
            val p = number(record, "$price$n")?.takeIf { it.signum() > 0 } ?: return@mapNotNull null
            KisPriceLevel(p, number(record, "$quantity$n") ?: BigDecimal.ZERO)
        }
        return KisOrderBook(symbol, levels("ASKP", "ASKP_RSQN"), levels("BIDP", "BIDP_RSQN"), today.atTime(at).atZone(seoul).toInstant())
    }

    fun koreanToday(now: Instant): LocalDate = now.atZone(seoul).toLocalDate()

    private fun clock(value: String?): LocalTime? = runCatching { LocalTime.parse(value.orEmpty().trim(), time) }.getOrNull()

    private fun number(record: Map<String, String>, key: String): BigDecimal? = record[key]?.trim()?.takeIf { it.isNotEmpty() }?.toBigDecimalOrNull()
}
