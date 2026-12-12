package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonFormat
import com.pass.core.Broker
import com.pass.core.Currency
import java.math.BigDecimal
import java.time.Instant

/**
 * GET /internal/v1/broker/quotes/{market}/{symbol}?exchange= (06-증권사-연결.md 6-6). Paper connection only.
 * `market` is DOMESTIC or OVERSEAS; overseas needs `exchange` (NAS, NYS, AMS). Prices are JSON strings.
 * `prevClose` is the base price the change is measured from (KIS 기준가 / 전일종가). `fetchedAt` is when the broker
 * server received the answer; KIS's current-price REST gives no exchange time.
 */
data class BrokerQuote(
    val environment: String,
    val broker: Broker,
    val market: String,
    val exchange: String?,
    val symbol: String,
    val currency: Currency,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val prevClose: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val open: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val high: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val low: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val volume: BigDecimal?,
    val fetchedAt: Instant,
)
