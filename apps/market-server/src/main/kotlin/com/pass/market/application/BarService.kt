package com.pass.market.application

import com.pass.contracts.internal.broker.BarIntervals
import com.pass.contracts.internal.broker.PriceBar
import com.pass.contracts.internal.market.MarketBars
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.contracts.redis.QuoteVisibility
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import java.time.LocalDate

/** Past bars of one source (06 6-6 봉): the bar size, the days (market's own dates), oldest first. */
interface BarFeed {
    val sourceId: String

    /** Throws [QuoteFeedFailure] when this source cannot answer; the next source is asked. */
    fun bars(key: SymbolKey, interval: String, from: LocalDate, to: LocalDate): Pair<String, List<PriceBar>>
}

/**
 * Past bars for the user's own calculations (04 6.3 과거 봉, 07 A15). Sources are picked like the strategy's live quotes:
 * enabled, serving the market and allowed for the owner's own account ([OwnAccountQuoteUse]: KIS, Upbit, Bithumb — never
 * Toss or KRX), by priority, the next one when one fails. Not the screen's `visibleTo`: the result goes to that user only.
 */
class BarService(private val feeds: List<BarFeed>, private val settings: SourceSettings, private val log: MarketLog,
                 private val ownUse: Map<String, Boolean> = OwnAccountQuoteUse.DEFAULTS) {
    fun bars(key: SymbolKey, interval: String, from: LocalDate, to: LocalDate): MarketBars {
        if (interval !in BarIntervals.ALL) throw QuoteUnavailable("INTERVAL_NOT_SUPPORTED", 400, "봉 간격은 1d, 1m입니다.")
        val longest = if (interval == BarIntervals.MINUTE) 2L else 366L
        if (from.isAfter(to) || from.plusDays(longest).isBefore(to)) throw QuoteUnavailable("INVALID_RANGE", 400, "기간을 확인해 주세요.")
        val plan = plan(key.market).filter { setting -> feeds.any { it.sourceId == setting.id } }
        if (plan.isEmpty()) throw QuoteUnavailable("NO_OWN_USE_SOURCE", 503, "지난 시세를 받을 수 있는 출처가 없습니다.")
        val failures = mutableListOf<QuoteFeedFailure>()
        for (setting in plan) {
            val feed = feeds.first { it.sourceId == setting.id }
            try {
                val (currency, bars) = feed.bars(key, interval, from, to)
                if (failures.isNotEmpty()) log.fallback(key, failures.map { it.sourceId }, setting.id)
                val visibility = if (setting.shareWithOtherUsers) QuoteVisibility.SHARED else QuoteVisibility.OWNER_ONLY
                return MarketBars(key.market.name, key.id.substringAfter(':'), interval, setting.id, setting.attribution, visibility.name, currency, bars)
            } catch (failure: QuoteFeedFailure) {
                failures += failure
                log.sourceFailed(key, failure)
            }
        }
        if (failures.all { it.kind == FeedFailureKind.NOT_FOUND }) throw QuoteUnavailable("SYMBOL_NOT_FOUND", 404, "시세를 찾을 수 없는 종목입니다.")
        throw QuoteUnavailable("BARS_UNAVAILABLE", 503, "지난 시세를 받지 못했습니다. 잠시 후 다시 시도해 주세요.")
    }

    private fun plan(market: QuoteMarket): List<SourceSetting> = settings.all()
        .filter { it.enabled && market in it.markets && ownUse[it.id] == true }
        .sortedWith(compareBy({ it.priority }, { it.id }))
}
