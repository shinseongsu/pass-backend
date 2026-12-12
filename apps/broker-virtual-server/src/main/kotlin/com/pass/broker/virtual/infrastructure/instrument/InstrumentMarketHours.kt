package com.pass.broker.virtual.infrastructure.instrument

import com.pass.broker.virtual.application.port.MarketHours
import com.pass.core.Market
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Regular session now, from instrument `GET /internal/v1/calendar/now` (03 6.5), cached 30 s. When instrument fails the
 * last answer is used only while younger than 2 minutes, with its original time (아키텍처 E-9); after that → null
 * (unknown), so a session answer never outlives instrument going quiet.
 */
class InstrumentMarketHours(private val instrument: InternalClient, private val clock: Clock) : MarketHours {
    data class Now(val market: String = "", val tradingDay: Boolean = false, val session: String? = null)

    private val cache = ConcurrentHashMap<Market, Pair<Instant, Boolean?>>()

    override fun open(market: Market): Boolean? {
        if (market.continuous) return true
        val now = clock.instant()
        val old = cache[market]
        old?.takeIf { Duration.between(it.first, now) < TTL }?.let { return it.second }
        val answer = runCatching { instrument.get<Now>("/internal/v1/calendar/now", mapOf("market" to market.calendarName)) }
            .map { it.tradingDay && it.session == "REGULAR" }
            .getOrElse { return old?.takeIf { Duration.between(it.first, now) <= STALE_LIMIT }?.second }
        cache[market] = now to answer
        return answer
    }

    private companion object {
        val TTL: Duration = Duration.ofSeconds(30)
        val STALE_LIMIT: Duration = Duration.ofMinutes(2)
    }
}

/** Last trade price per symbol in memory (the fill engine's QuoteSource, 09 3장). Lost on restart; the next quote refills it. */
class MemoryQuoteBook : com.pass.broker.virtual.application.port.QuoteBook {
    private val prices = ConcurrentHashMap<String, com.pass.broker.virtual.domain.TradePrice>()
    override fun latest(market: Market, symbol: String) = prices["$market:$symbol"]
    override fun put(price: com.pass.broker.virtual.domain.TradePrice) { prices["${price.market}:${price.symbol}"] = price }
}
