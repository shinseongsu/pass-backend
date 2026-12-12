package com.pass.contracts.internal.broker

import com.pass.core.Broker
import java.math.BigDecimal
import java.time.Instant

/**
 * `GET /internal/v1/broker/markets/CRYPTO` (06 6-14, 19-d): the KRW pairs Upbit lists now, from `GET /v1/market/all?is_details=true`
 * (upbit-docs `list-trading-pairs`). Caller: instrument-server only (C-13: names are Upbit data too, never shown to other
 * users by this call). A pair missing from the list is treated as delisted by instrument (C-9).
 */
data class CryptoMarketList(val broker: Broker, val markets: List<CryptoMarketItem>, val fetchedAt: Instant)

/** [warning] = `market_event.warning` (유의 종목); [cautions] = the `market_event.caution` kinds that are true (주의 종목). */
data class CryptoMarketItem(val symbol: String, val nameKo: String, val nameEn: String?, val warning: Boolean, val cautions: List<String>)

/**
 * Upbit KRW market order facts used by every crypto order check (19-e 기획 1-2·1-4·6-2, 사용자 채택 2026-12-12).
 * Documented exchange rules, not policy knobs, so they are constants here rather than settings.
 */
object CryptoTrading {
    /** Quantities, prices and KRW amounts keep 8 decimals (C-6, Upbit FAQ: the 9th decimal is cut). */
    const val SCALE = 8

    /** Smallest order, KRW (`docs/krw-market-info` 47~49줄): limit price × quantity, market buy amount, market sell value. */
    val MIN_ORDER_KRW: BigDecimal = BigDecimal("5000")
}
