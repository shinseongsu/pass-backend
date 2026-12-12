package com.pass.market.domain

import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** One `broker.health` value as kept by market (06 7-4). `reason`, failure counts and upstream are not kept: not for screens. */
data class FeedState(val broker: String, val environment: String, val component: String, val status: String, val since: Instant,
                     val version: Long, val receivedAt: Instant)

/** What the screen may see (결정 B9): no reasons, no addresses, no keys. `market` is null for an environment we cannot place. */
data class FeedView(val market: String?, val broker: String, val component: String, val status: String, val since: Instant)

/**
 * [state]/[since] are the screen's banner (화면 9회차와 맞춤): `OK` (UP, and also UNKNOWN — nothing heard yet is no banner),
 * `DEGRADED`, `DOWN`; [since] = when the oldest broken feed broke, or null when OK. [status]/[feeds] are the details.
 */
data class FeedHealthView(val state: String, val since: Instant?, val status: String, val checkedAt: Instant, val feeds: List<FeedView>)

/**
 * 시세 전체 장애 (결정 B9). Brokers send `broker.health` when a quote connection goes up or down and once a minute, so a
 * feed with nothing newer than [staleAfter] is `UNKNOWN` (the broker server itself may be gone). Overall:
 * `UP` all quote feeds up · `DEGRADED` some up · `DOWN` none up but at least one known · `UNKNOWN` nothing heard yet
 * (e.g. the first minute after market starts). One symbol going STALE is not this (04 5.1, `QuoteState.STALE`).
 */
class FeedHealthBook(private val staleAfter: Duration) {
    private val feeds = ConcurrentHashMap<String, FeedState>()

    /** Keeps the newer version per key (`aggregateVersion` only grows, 06 7-4). Returns true when stored. */
    fun record(key: String, state: FeedState): Boolean {
        var stored = false
        feeds.compute(key) { _, old -> if (old == null || state.version > old.version) state.also { stored = true } else old }
        return stored
    }

    fun view(now: Instant): FeedHealthView {
        val quoteFeeds = feeds.values.filter { QUOTE in it.component }.sortedWith(compareBy({ it.broker }, { it.environment }, { it.component }))
            .map { f ->
                val fresh = Duration.between(f.receivedAt, now) <= staleAfter
                FeedView(market(f.environment), f.broker, f.component, if (fresh) f.status else UNKNOWN, f.since)
            }
        val up = quoteFeeds.count { it.status == UP }
        val status = when {
            quoteFeeds.isEmpty() -> UNKNOWN
            up == quoteFeeds.size -> UP
            up > 0 -> DEGRADED
            else -> DOWN
        }
        val broken = quoteFeeds.filter { it.status != UP }
        val state = if (status == DOWN || status == DEGRADED) status else OK
        return FeedHealthView(state, if (state == OK) null else broken.minOfOrNull { it.since }, status, now, quoteFeeds)
    }

    private fun market(environment: String): String? = when (environment.substringBefore('-')) {
        "kr" -> "DOMESTIC"
        "us" -> "OVERSEAS"
        else -> null
    }

    companion object {
        const val OK = "OK"
        const val UP = "UP"
        const val DEGRADED = "DEGRADED"
        const val DOWN = "DOWN"
        const val UNKNOWN = "UNKNOWN"
        private const val QUOTE = "QUOTE"
    }
}
