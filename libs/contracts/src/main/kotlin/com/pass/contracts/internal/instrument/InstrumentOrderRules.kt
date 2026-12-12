package com.pass.contracts.internal.instrument

import com.pass.contracts.event.TickBand

/**
 * `GET /internal/v1/instruments/{exchange}/{symbol}/order-rules` (03 6.5): what an order check needs about one
 * instrument (05 6-7 3번 종목·거래 정지, 5번 호가 단위). Tick bands are the ones in force on the exchange's local
 * date. 404 `INSTRUMENT_NOT_FOUND` when the instrument is unknown. Callers: risk-server (and other order checks).
 */
data class InstrumentOrderRules(
    val exchange: String,
    val symbol: String,
    val market: String,
    val type: String,
    val currency: String,
    val listed: Boolean,
    val tradingHalted: Boolean,
    val tickBands: List<TickBand>,
    /** 19-d C-9: Upbit 유의·주의 (warn only, never refuse). */
    val warning: Boolean = false,
    val cautions: List<String> = emptyList(),
)
