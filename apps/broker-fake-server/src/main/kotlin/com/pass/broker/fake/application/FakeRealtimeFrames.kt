package com.pass.broker.fake.application

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Made-up KIS realtime records in the spec's column order (실시간-003 H0STCNT0: 47 columns, 실시간-004 H0STASP0: 63).
 * Only the columns broker-kis reads carry values; the others are empty, as KIS allows empty fields. Not real prices.
 */
object FakeRealtimeFrames {
    const val TRADE = "H0STCNT0"
    const val ORDERBOOK = "H0STASP0"
    private const val TRADE_WIDTH = 47
    private const val ORDERBOOK_WIDTH = 63
    private val seoul = ZoneId.of("Asia/Seoul")

    fun trade(symbol: String, at: Instant, tick: Long): String {
        val base = base(symbol)
        val price = price(base, tick)
        val change = price - base
        val fields = MutableList(TRADE_WIDTH) { "" }
        val local = at.atZone(seoul)
        fields[0] = symbol
        fields[1] = local.format(DateTimeFormatter.ofPattern("HHmmss"))
        fields[2] = price.toPlainString()
        fields[3] = when (change.signum()) { 1 -> "2"; 0 -> "3"; else -> "5" }
        fields[4] = change.toPlainString()
        fields[5] = change.multiply(BigDecimal(100)).divide(base, 2, RoundingMode.HALF_UP).toPlainString()
        fields[7] = base.toPlainString()
        fields[8] = price.max(base).toPlainString()
        fields[9] = price.min(base).toPlainString()
        fields[12] = "${tick % 7 + 1}"
        fields[13] = "${tick * 4 + 1000}"
        fields[14] = (price * BigDecimal(tick * 4 + 1000)).toPlainString()
        fields[33] = local.format(DateTimeFormatter.ofPattern("yyyyMMdd"))
        fields[46] = "2"
        return "0|$TRADE|001|${fields.joinToString("^")}"
    }

    fun orderBook(symbol: String, at: Instant, tick: Long): String {
        val price = price(base(symbol), tick)
        val fields = MutableList(ORDERBOOK_WIDTH) { "" }
        fields[0] = symbol
        fields[1] = at.atZone(seoul).format(DateTimeFormatter.ofPattern("HHmmss"))
        fields[2] = "0"
        for (n in 1..10) {
            fields[2 + n] = (price + BigDecimal(n * 100)).toPlainString()
            fields[12 + n] = (price - BigDecimal(n * 100)).toPlainString()
            fields[22 + n] = "${n * 10 + tick % 5}"
            fields[32 + n] = "${n * 12 + tick % 3}"
        }
        return "0|$ORDERBOOK|001|${fields.joinToString("^")}"
    }

    private fun base(symbol: String) = BigDecimal(Math.floorMod(symbol.hashCode(), 190_000) + 10_000).setScale(0)

    // Within ±3% of the base, moving every tick; multiples of 100 so the order book steps look plausible.
    private fun price(base: BigDecimal, tick: Long): BigDecimal {
        val step = Math.floorMod(tick * 7919L, 61L) - 30
        return base.multiply(BigDecimal.ONE + BigDecimal(step).movePointLeft(3)).divide(BigDecimal(100), 0, RoundingMode.HALF_UP) * BigDecimal(100)
    }
}
