package com.pass.risk.infrastructure.instrument

import com.pass.contracts.internal.instrument.InstrumentOrderRules
import com.pass.core.Market
import com.pass.risk.application.port.ReferenceData
import com.pass.risk.domain.InstrumentFacts
import com.pass.risk.domain.TickStep
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * instrument-server (03 6.5): order rules of one instrument (`/internal/v1/instruments/{exchange}/{symbol}/order-rules`),
 * regular session now (`/internal/v1/calendar/now`) and the latest USD/KRW
 * (`/internal/v1/fx/latest`), each cached 30 s. When instrument does not answer, the last cached value is used; with
 * nothing cached the answer is null and the check refuses (05 10장 "instrument 다운").
 */
class InstrumentReference(private val instrument: InternalClient, private val clock: Clock) : ReferenceData {
    data class Now(val market: String = "", val tradingDay: Boolean = false, val session: String? = null)
    data class Fx(val pair: String = "", val rate: BigDecimal? = null)

    private val cache = ConcurrentHashMap<String, Pair<Instant, Any?>>()

    /**
     * 05 6-7 3번·5번. A 404 is a fact ("no such instrument") and is cached like an answer; any other failure falls back to
     * the last cached answer, and with none the order is refused (05 10장 "instrument 다운"). Instead of the memory copy
     * of 05 10장 this is a 30-second cache per instrument (05 13-1), and the fallback lasts at most an hour (G-7).
     */
    override fun instrument(exchange: String, symbol: String): InstrumentFacts = cached("instrument:$exchange:$symbol", INSTRUMENT_STALE_LIMIT) {
        try {
            val rules = instrument.get<InstrumentOrderRules>("/internal/v1/instruments/$exchange/$symbol/order-rules")
            InstrumentFacts.Known(rules.listed, rules.tradingHalted, rules.tickBands.map { TickStep(it.from, it.to, it.tick) })
        } catch (failure: InternalCallFailure) {
            if (failure.status == 404) InstrumentFacts.Unknown else throw failure
        }
    } ?: InstrumentFacts.Unavailable

    override fun sessionOpen(market: Market): Boolean? = cached("session:$market", SESSION_STALE_LIMIT) {
        instrument.get<Now>("/internal/v1/calendar/now", mapOf("market" to market.calendarName))
            .let { it.tradingDay && it.session == "REGULAR" }
    }

    override fun usdKrw(): BigDecimal? = cached("fx:USDKRW", FX_STALE_LIMIT) {
        instrument.get<Fx>("/internal/v1/fx/latest", mapOf("pair" to "USDKRW")).rate?.takeIf { it.signum() > 0 }
    }

    /**
     * Fresh for 30 s. When instrument fails, the last answer is used only while it is younger than [staleLimit], keeping its
     * original time (아키텍처 E-9): "the session is open" must not outlive the session because instrument went quiet.
     */
    @Suppress("UNCHECKED_CAST")
    private fun <T> cached(key: String, staleLimit: Duration = Duration.ofDays(3650), load: () -> T?): T? {
        val now = clock.instant()
        val old = cache[key]
        old?.takeIf { Duration.between(it.first, now) < TTL }?.let { return it.second as T? }
        val fresh = runCatching(load).getOrElse {
            return old?.takeIf { Duration.between(it.first, now) <= staleLimit }?.second as T?
        }
        // 보안 점검 6회차 L-25: one entry per symbol ever ordered (404s too), so a user sending orders for made-up symbols
        // grew this map without end. Past the cap, expired instrument entries go; session and FX keep their fallback.
        if (cache.size >= MAX_ENTRIES) cache.entries.removeIf { it.key.startsWith("instrument:") && Duration.between(it.value.first, now) >= TTL }
        cache[key] = now to fresh
        return fresh
    }

    /** Entries held now (tests). */
    internal fun cachedCount(): Int = cache.size

    private companion object {
        val TTL: Duration = Duration.ofSeconds(30)
        /** Above this many entries, expired instrument answers are dropped (L-25). Not a policy number: only memory. */
        const val MAX_ENTRIES = 10_000
        /** A session answer older than this is not trusted while instrument is down: the check refuses (05 10장). */
        val SESSION_STALE_LIMIT: Duration = Duration.ofMinutes(2)
        /**
         * 아키텍처 G-7: an instrument's listed/halted/tick answer is trusted for at most an hour of instrument trouble; then the
         * order is refused (05 10장) instead of passing a halt that started meanwhile.
         */
        val INSTRUMENT_STALE_LIMIT: Duration = Duration.ofHours(1)
        /** The last USD/KRW rate stays usable for a day of instrument trouble (rates are daily values). */
        val FX_STALE_LIMIT: Duration = Duration.ofDays(1)
    }
}
