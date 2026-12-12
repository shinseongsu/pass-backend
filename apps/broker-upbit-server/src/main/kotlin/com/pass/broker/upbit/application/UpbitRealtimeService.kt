package com.pass.broker.upbit.application

import com.pass.contracts.event.BrokerQuotePayload
import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.core.Broker
import com.pass.support.logging.field
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import org.slf4j.LoggerFactory

/** One ticker message as the application sees it (no Upbit JSON). [changeRate] is a fraction (0.0064 = 0.64%). */
data class CoinTick(
    val symbol: String, val price: BigDecimal, val change: BigDecimal?, val changeRate: BigDecimal?, val open: BigDecimal?,
    val high: BigDecimal?, val low: BigDecimal?, val tradeVolume: BigDecimal?, val volume: BigDecimal?, val tradeAmount: BigDecimal?,
    val tradedAt: Instant,
)

/** The exchange's realtime ticker connection. */
fun interface TickerFeed {
    fun subscribe(symbols: List<String>)
}

/** `broker.quote` out (sent straight to Kafka; a lost tick is replaced by the next). */
fun interface QuotePublisher {
    fun publish(payload: BrokerQuotePayload)
}

/**
 * 19-d realtime coins (06 6-14, 04 13-2 "19-d에서 바꿀 것" 3): one Upbit WebSocket receives the ticker of every KRW pair
 * Upbit lists (at most [maxCodes]), so resting coin orders fill around the clock without anyone watching (C-3). Ticks are
 * kept as the latest per pair and sent every flush (500 ms), so `broker.quote` carries at most two values per pair per
 * second. Public data without a key; who may see it is market-server's rule (04 2-1, 업비트 약관 제5조).
 */
class UpbitRealtimeService(
    private val data: UpbitMarketData,
    private val feed: TickerFeed,
    private val publisher: QuotePublisher,
    private val maxCodes: Int,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger("broker.upbit.realtime")
    private val latest = ConcurrentHashMap<String, CoinTick>()
    private val sequence = AtomicLong()
    @Volatile var codes: List<String> = emptyList()
        private set

    /** Reads Upbit's pair list and subscribes to it. A failed read keeps the current list. */
    fun refreshCodes() {
        val pairs = runCatching { data.krwPairs() }.getOrElse {
            log.atWarn().field("event", "broker.realtime.codes").field("result", "failed").field("errorClass", it.javaClass.simpleName)
                .log("broker.realtime.codes")
            return
        }
        val wanted = pairs.map { it.symbol }.filter { it.matches(CryptoQuotes.PAIR) }.sorted().take(maxCodes)
        if (wanted.isEmpty()) return
        if (wanted != codes) {
            log.atInfo().field("event", "broker.realtime.codes").field("result", "changed").field("count", wanted.size).log("broker.realtime.codes")
            codes = wanted
        }
        feed.subscribe(wanted)
    }

    fun onTick(tick: CoinTick) {
        latest.merge(tick.symbol, tick) { old, new -> if (new.tradedAt >= old.tradedAt) new else old }
    }

    /** Sends the latest value of every pair that ticked since the last flush. */
    fun flush() {
        val now = clock.instant()
        latest.keys.toList().forEach { symbol ->
            val tick = latest.remove(symbol) ?: return@forEach
            publisher.publish(BrokerQuotePayload(Broker.UPBIT.name, CryptoQuotes.MARKET, Broker.UPBIT.name, tick.symbol, "STREAM", "PUBLIC",
                tick.price, tick.change, tick.changeRate?.movePointRight(2), tick.tradeVolume, tick.volume, null, null, tick.tradedAt, now,
                false, sequence.incrementAndGet(), tick.open, tick.high, tick.low, tick.tradeAmount))
        }
    }
}
