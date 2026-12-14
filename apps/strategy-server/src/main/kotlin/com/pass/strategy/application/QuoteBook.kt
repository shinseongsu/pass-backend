package com.pass.strategy.application

import com.pass.strategy.domain.MinuteBars
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import org.springframework.stereotype.Component

/** One usable live quote (07 A7: `state=LIVE` and a source allowed for the owner's own account). */
data class LiveQuote(val market: String, val symbol: String, val price: BigDecimal, val changeRate: BigDecimal?, val tradedAt: Instant,
                     val source: String)

/** The latest usable quote and the closed bars per (market, symbol), in memory only (A5: no Redis). */
@Component
class QuoteBook(private val settings: StrategySettings) {
    private val latest = ConcurrentHashMap<Pair<String, String>, LiveQuote>()
    private val bars = ConcurrentHashMap<Pair<String, String>, MinuteBars>()

    /** Stores [quote]; true when it closed a bar of its symbol. Older quotes than the stored one are ignored. */
    fun offer(quote: LiveQuote): Boolean {
        val key = quote.market to quote.symbol
        val stored = latest[key]
        if (stored != null && stored.tradedAt.isAfter(quote.tradedAt)) return false
        latest[key] = quote
        return bars.computeIfAbsent(key) { MinuteBars(settings.barSize) }.let { synchronized(it) { it.add(quote.price, quote.tradedAt) } }
    }

    fun latest(market: String, symbol: String): LiveQuote? = latest[market to symbol]

    /** The latest quote if it is no older than the strategy limit (3 s, 사용자 결정 E-10) at [now]. */
    fun fresh(market: String, symbol: String, now: Instant): LiveQuote? =
        latest(market, symbol)?.takeIf { !it.tradedAt.plus(settings.quoteMaxAge).isBefore(now) }

    fun closes(market: String, symbol: String): List<BigDecimal> = bars[market to symbol]?.let { synchronized(it) { it.closes() } }.orEmpty()

    /** Drops the bars of a symbol (07 A7 권리락일: old prices must not feed the averages). */
    fun reset(market: String, symbol: String) { bars.remove(market to symbol) }
}
