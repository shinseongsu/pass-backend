package com.pass.data.flink.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The market's own trading day of an instant (08 4.2): Korea and crypto by Korean time, the US by New York time, so a
 * US session that crosses midnight in Korea stays one day. Same rule as core-enum Market.zone and dbt `trading_date`.
 */
object TradingDay {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val newYork = ZoneId.of("America/New_York")

    fun of(market: String, at: Long): LocalDate =
        Instant.ofEpochMilli(at).atZone(if (market == "OVERSEAS") newYork else seoul).toLocalDate()
}
