package com.pass.broker.virtual.application

import com.pass.broker.virtual.domain.FeeSchedule
import com.pass.core.Market
import java.math.BigDecimal
import java.time.Duration

/**
 * Account terms are settings, never constants in code (09 14장). [provisional] = true would tell the screen to label
 * them "임시값"; since 2026-12-10 (B3·B5·B6) they are decided and the setting is false.
 * [fillSources]: per market, the only quote sources a fill may use (19-d C-4: coins fill on Upbit prices only; Bithumb
 * values a holding but never fills). A market missing here fills on any source its own-account rule allows.
 * [minOrderAmount]: the smallest order per market in the account currency (coins: Upbit KRW market 5,000원).
 */
data class VirtualSettings(
    val provisional: Boolean,
    val openingCash: Map<Market, BigDecimal>,
    /** B5: `fees.<시장>.<유형>` — per market, per instrument type (STOCK, ETF, ETN, CRYPTO). */
    val fees: Map<Market, Map<String, FeeSchedule>>,
    val settlement: String,
    val marketOrderBufferRate: BigDecimal,
    val quoteMaxAge: Duration,
    val requireRegularSession: Boolean,
    val fillSources: Map<Market, Set<String>> = emptyMap(),
    val minOrderAmount: Map<Market, BigDecimal> = emptyMap(),
) {
    /**
     * The rates for an order of [type] in [market]. A type without its own row, or an order whose type is unknown (null:
     * trade could not look it up, or an order from before B5), pays the market's default type: STOCK, coins CRYPTO.
     * For a domestic ETF that means the stock tax — charged rather than silently skipped.
     */
    fun fees(market: Market, type: String?): FeeSchedule {
        val rows = fees[market].orEmpty()
        return type?.let(rows::get) ?: rows[defaultType(market)] ?: FeeSchedule(BigDecimal.ZERO, BigDecimal.ZERO)
    }

    /** May a price from [sourceId] fill an order of [market]? */
    fun fills(market: Market, sourceId: String?): Boolean = fillSources[market]?.let { sourceId in it } ?: true

    /** Is [market] limited to its regular session now? Never for markets that trade around the clock (C-3). */
    fun sessionBound(market: Market): Boolean = requireRegularSession && !market.continuous

    companion object {
        /** The type whose rates an order of unknown type pays, and the one `terms.fees` shows. */
        fun defaultType(market: Market): String = if (market == Market.CRYPTO) "CRYPTO" else "STOCK"
    }
}
