package com.pass.account.domain.daily

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Trade dates are the market's local date (03 4.1 `trade_date`): Seoul for DOMESTIC and CRYPTO, New York for OVERSEAS (the
 * US exchanges, summer time included). Holidays are instrument's business; this only names the day.
 */
object MarketDays {
    private val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
    private val NEW_YORK: ZoneId = ZoneId.of("America/New_York")

    /** Coins count days in Korea (19-d C-7: KST 0시), like DOMESTIC. */
    fun zone(market: String): ZoneId = if (market == "OVERSEAS") NEW_YORK else SEOUL

    /** Trades around the clock (CRYPTO): no weekend, no holiday calendar. */
    fun continuous(market: String): Boolean = market == "CRYPTO"

    fun today(market: String, at: Instant): LocalDate = at.atZone(zone(market)).toLocalDate()

    /** The first instant of [date] in the market's zone. */
    fun startOf(market: String, date: LocalDate): Instant = date.atStartOfDay(zone(market)).toInstant()
}
