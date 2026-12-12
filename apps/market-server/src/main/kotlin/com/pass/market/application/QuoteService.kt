package com.pass.market.application

import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.QuoteFeed
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Quote
import com.pass.market.domain.SourcePlan
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import com.pass.support.concurrency.VirtualCoroutines
import java.time.Clock
import java.time.Duration
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll

/** A quote as one user may see it, with the source's attribution (04 2-1 "화면에 출처 표시"). */
data class QuoteView(val quote: Quote, val attribution: String, val ageMillis: Long, val cached: Boolean)

class QuoteUnavailable(val code: String, val status: Int, message: String) : RuntimeException(message)

/**
 * Current price through the user's source plan: reuse a fresh Redis value from a source this user may see,
 * otherwise ask each source in priority order and fall back to the next one when it fails.
 */
class QuoteService(
    private val feeds: List<QuoteFeed>,
    private val store: QuoteStore,
    private val settings: SourceSettings,
    private val reuseFor: Duration,
    private val clock: Clock,
    private val log: MarketLog,
    /** 19-d: false = a coin pair instrument does not list (never asked of an exchange). */
    private val known: (SymbolKey) -> Boolean = { true },
) {
    fun quote(key: SymbolKey, userId: String?): QuoteView {
        // Only the sources serving this market (04 2-1 `markets`): a coin pair never goes to KIS, a stock never to Upbit.
        val plan = SourcePlan.forUser(settings.all(), userId, key.market)
        if (plan.isEmpty()) throw QuoteUnavailable("NO_SHAREABLE_SOURCE", 503, "지금 보여 드릴 수 있는 시세 출처가 없습니다.")
        if (!known(key)) throw QuoteUnavailable("SYMBOL_NOT_FOUND", 404, "시세를 찾을 수 없는 종목입니다.")
        val cached = runCatching { store.latest(key) }.onFailure { log.storeFailed("read", it) }.getOrNull()
        val cachedSetting = cached?.let { hit -> plan.firstOrNull { it.id == hit.sourceId } }
        if (cached != null && cachedSetting != null && age(cached) <= reuseFor.toMillis()) return view(cached, cachedSetting, true)
        val failures = mutableListOf<QuoteFeedFailure>()
        for (setting in plan) {
            val feed = feeds.firstOrNull { it.sourceId == setting.id } ?: continue
            try {
                val quote = feed.fetch(key)
                if (failures.isNotEmpty()) log.fallback(key, failures.map { it.sourceId }, setting.id)
                runCatching { store.save(quote, setting.shareWithOtherUsers) }.onFailure { log.storeFailed("write", it) }
                return view(quote, setting, false)
            } catch (failure: QuoteFeedFailure) {
                failures += failure
                log.sourceFailed(key, failure)
            }
        }
        if (failures.isNotEmpty() && failures.all { it.kind == FeedFailureKind.NOT_FOUND }) {
            throw QuoteUnavailable("SYMBOL_NOT_FOUND", 404, "시세를 찾을 수 없는 종목입니다.")
        }
        throw QuoteUnavailable("QUOTE_UNAVAILABLE", 503, "모든 시세 출처에서 값을 받지 못했습니다. 잠시 후 다시 시도해 주세요.")
    }

    /** Several symbols at once, each on its own virtual thread (01 3.6). Failures stay per symbol. */
    fun quotes(keys: List<SymbolKey>, userId: String?): List<Result<QuoteView>> = VirtualCoroutines.runBlocking {
        keys.map { key -> async { runCatching { quote(key, userId) } } }.awaitAll()
    }

    /** The source order this user gets, for the screen's "출처" line. */
    fun plan(userId: String?): List<SourceSetting> = SourcePlan.forUser(settings.all(), userId)

    private fun age(quote: Quote) = Duration.between(quote.fetchedAt, clock.instant()).toMillis()

    private fun view(quote: Quote, setting: SourceSetting, cached: Boolean) = QuoteView(quote, setting.attribution, age(quote).coerceAtLeast(0), cached)
}
