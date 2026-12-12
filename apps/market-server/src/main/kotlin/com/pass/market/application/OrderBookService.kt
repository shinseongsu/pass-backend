package com.pass.market.application

import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.OrderBookFeed
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.OrderBook
import com.pass.market.domain.SourcePlan
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** An order book as one user may see it, with the source's attribution (04 2-1). */
data class OrderBookView(val book: OrderBook, val attribution: String, val ageMillis: Long, val cached: Boolean)

/**
 * Order book over REST (04 6.2 `GET /api/v1/market/orderbooks/{market}/{symbol}`) through the user's source plan for the
 * key's market, falling back like [QuoteService]. Only sources with an [OrderBookFeed] can answer (the crypto exchanges,
 * 06 6-14); for stocks the order book reaches the screen over SSE only. A fresh answer is reused for [reuseFor] so many
 * screens do not spend the exchange's per-IP limit (Upbit 10 per second); the copy is kept per source, so a user only
 * gets a copy from a source in their own plan.
 */
class OrderBookService(
    private val feeds: List<OrderBookFeed>,
    private val settings: SourceSettings,
    private val reuseFor: Duration,
    private val clock: Clock,
    private val log: MarketLog,
) {
    private val recent = ConcurrentHashMap<Pair<String, SymbolKey>, Pair<OrderBook, Instant>>()

    fun orderBook(key: SymbolKey, userId: String?): OrderBookView {
        val plan = SourcePlan.forUser(settings.all(), userId, key.market)
        if (plan.isEmpty()) throw QuoteUnavailable("NO_SHAREABLE_SOURCE", 503, "지금 보여 드릴 수 있는 시세 출처가 없습니다.")
        val usable = plan.mapNotNull { setting -> feeds.firstOrNull { it.sourceId == setting.id }?.let { setting to it } }
        if (usable.isEmpty()) throw QuoteUnavailable("ORDERBOOK_UNAVAILABLE", 503, "이 종목은 아직 호가를 조회할 수 없습니다.")
        val now = clock.instant()
        usable.firstNotNullOfOrNull { (setting, _) ->
            recent[setting.id to key]?.takeIf { Duration.between(it.second, now) <= reuseFor }?.let { setting to it }
        }?.let { (setting, hit) -> return view(hit.first, setting, hit.second, true) }
        val failures = mutableListOf<QuoteFeedFailure>()
        for ((setting, feed) in usable) {
            try {
                val book = feed.orderBook(key)
                if (failures.isNotEmpty()) log.fallback(key, failures.map { it.sourceId }, setting.id)
                if (recent.size >= MAX_KEPT) recent.clear()
                recent[setting.id to key] = book to now
                return view(book, setting, now, false)
            } catch (failure: QuoteFeedFailure) {
                failures += failure
                log.sourceFailed(key, failure)
            }
        }
        if (failures.all { it.kind == FeedFailureKind.NOT_FOUND }) throw QuoteUnavailable("SYMBOL_NOT_FOUND", 404, "시세를 찾을 수 없는 종목입니다.")
        throw QuoteUnavailable("QUOTE_UNAVAILABLE", 503, "모든 시세 출처에서 값을 받지 못했습니다. 잠시 후 다시 시도해 주세요.")
    }

    private fun view(book: OrderBook, setting: SourceSetting, at: Instant, cached: Boolean) =
        OrderBookView(book, setting.attribution, Duration.between(at, clock.instant()).toMillis().coerceAtLeast(0), cached)

    private companion object {
        /** Only answered pairs are kept; a few hundred real pairs exist, so this bound is never reached in normal use. */
        const val MAX_KEPT = 2000
    }
}
