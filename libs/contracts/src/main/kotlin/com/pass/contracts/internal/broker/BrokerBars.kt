package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonFormat
import com.pass.core.Broker
import com.pass.core.Currency
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * One price bar (06 6-6 봉, 07 A15). [openAt]: when the bar starts (UTC); [tradingDate]: the market's own trading day
 * (KIS 영업일자, Upbit `candle_date_time_kst` date). Prices are plain decimal strings, never exponent notation.
 */
data class PriceBar(
    val openAt: Instant,
    val tradingDate: LocalDate,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val open: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val high: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val low: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val close: BigDecimal,
)

/**
 * `GET /internal/v1/broker/bars/{market}/{symbol}?interval=1d|1m&from=&to=&exchange=` (06 6-6 봉, market-server only).
 * [interval]: `1d` or `1m` ([BarIntervals]). [bars]: oldest first, only bars that traded.
 */
data class BrokerBars(
    val broker: Broker,
    val market: String,
    val exchange: String?,
    val symbol: String,
    val interval: String,
    val currency: Currency,
    val bars: List<PriceBar>,
)

/** Bar sizes the bar APIs know (07 A15-1): one day, one minute. */
object BarIntervals {
    const val DAY = "1d"
    const val MINUTE = "1m"
    val ALL = setOf(DAY, MINUTE)
}
