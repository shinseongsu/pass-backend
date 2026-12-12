package com.pass.market.application

import com.pass.market.application.port.QuoteFeed
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Channel
import java.math.BigDecimal
import java.math.MathContext
import java.time.Clock
import java.time.Duration

/** Where a price gap goes: a metric (`pass_market_source_price_gap_ratio`) in infrastructure. */
fun interface SourceGaps {
    fun record(market: String, shown: String, other: String, ratio: Double)
}

/**
 * 출처끼리 값 대조 (04 2-1, 사용자 결정 2026-12-09): for symbols on screen, sources marked `compare` are read in the
 * background and their price compared with the stored one. A gap above [threshold] is logged as `quote.source.mismatch`.
 * Values are never changed and the compared value is never shown, so a source that may not be shown can still be used.
 */
class SourceCrossCheck(
    private val subscriptions: SubscriptionManager,
    private val store: QuoteStore,
    private val feeds: List<QuoteFeed>,
    private val settings: SourceSettings,
    private val gaps: SourceGaps,
    private val clock: Clock,
    private val log: MarketLog,
    private val threshold: BigDecimal = BigDecimal("0.01"),
    private val maxSymbols: Int = 10,
) {
    fun run() {
        val comparing = settings.all().filter { it.compare }.associate { it.id to it.markets }
        if (comparing.isEmpty()) return
        val keys = subscriptions.wanted().filter { it.channel == Channel.QUOTE }.map { it.key }.distinct().take(maxSymbols)
        for (key in keys) {
            val shown = runCatching { store.latest(key) }.getOrNull() ?: continue
            // Compare like with like: a stored value older than 10 s may simply be behind.
            if (Duration.between(shown.fetchedAt, clock.instant()) > Duration.ofSeconds(10)) continue
            feeds.filter { key.market in comparing[it.sourceId].orEmpty() && it.sourceId != shown.sourceId }.forEach { feed ->
                val other = try { feed.fetch(key) } catch (_: QuoteFeedFailure) { return@forEach }
                if (shown.price.signum() <= 0) return@forEach
                val ratio = (other.price - shown.price).abs().divide(shown.price, MathContext.DECIMAL64)
                gaps.record(key.market.name, shown.sourceId, other.sourceId, ratio.toDouble())
                if (ratio > threshold) log.mismatch(key, shown.sourceId, shown.price, other.sourceId, other.price, ratio)
            }
        }
    }
}
