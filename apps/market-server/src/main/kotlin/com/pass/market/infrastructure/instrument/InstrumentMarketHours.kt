package com.pass.market.infrastructure.instrument

import com.pass.market.application.port.MarketHours
import com.pass.market.domain.QuoteMarket
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Session now, from instrument `GET /internal/v1/calendar/now?market=DOMESTIC|US` (03 6.5), cached for [ttl]. Only the
 * regular session counts as open (04 사용자 결정 5: 정규장만). Unknown (instrument down, never answered) → null.
 */
class InstrumentMarketHours(private val instrument: InternalClient, private val clock: Clock, private val ttl: Duration = Duration.ofSeconds(30)) : MarketHours {
    data class Now(val market: String = "", val tradingDay: Boolean = false, val session: String? = null)

    private val cache = ConcurrentHashMap<QuoteMarket, Pair<Instant, Boolean?>>()

    /** Crypto trades around the clock (19-d C-3): always open. */
    override fun open(market: QuoteMarket): Boolean? {
        if (market.core.continuous) return true
        val now = clock.instant()
        cache[market]?.takeIf { Duration.between(it.first, now) < ttl }?.let { return it.second }
        val answer = runCatching { instrument.get<Now>(PATH, mapOf("market" to if (market == QuoteMarket.DOMESTIC) "DOMESTIC" else "US")) }
            .map { it.tradingDay && it.session == "REGULAR" }.getOrElse { cache[market]?.second }
        cache[market] = now to answer
        return answer
    }

    private companion object {
        const val PATH = "/internal/v1/calendar/now"
    }
}
