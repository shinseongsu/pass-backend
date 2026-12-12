package com.pass.market.application

import com.pass.market.application.port.MarketHours
import com.pass.market.application.port.QuoteWriter
import com.pass.market.domain.Channel
import com.pass.market.domain.SymbolKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * "Can this quote be trusted now?" (04 5.1 verifiedAt 규칙, 10장). A symbol's `verifiedAt` moves on with every new tick.
 * Without ticks it moves only when ALL hold: the broker connection is up and has received a frame (PINGPONG included)
 * within [frameAge], the broker confirmed the subscription (ACTIVE), Kafka lag is under [maxLag], and the market is
 * open. Otherwise it stops, and after [staleAfter] the symbol turns STALE (CLOSED when the market is closed).
 * Because market itself stops when it dies, an old `verifiedAt` is what risk sees then.
 */
class FreshnessMonitor(
    private val subscriptions: SubscriptionManager,
    private val writer: QuoteWriter,
    private val hours: MarketHours,
    private val hub: StreamHub,
    private val clock: Clock,
    private val log: MarketLog,
    private val staleAfter: Duration = Duration.ofSeconds(10),
    private val frameAge: Duration = Duration.ofSeconds(10),
    private val maxLag: Duration = Duration.ofSeconds(2),
) {
    private class Track(@Volatile var verifiedAt: Instant, @Volatile var state: String)

    private val tracks = ConcurrentHashMap<SymbolKey, Track>()
    @Volatile private var lagMillis = 0L

    /** A new tick was written for [key]. [lag] = market receive time − broker receive time. */
    fun ticked(key: SymbolKey, at: Instant, lag: Duration) {
        lagMillis = lag.toMillis()
        val track = tracks.computeIfAbsent(key) { Track(at, "LIVE") }
        track.verifiedAt = at
        if (track.state != "LIVE") change(key, track, "LIVE")
    }

    /** Every 2 seconds (04 5.1). */
    fun check() {
        val now = clock.instant()
        val status = subscriptions.refreshStatus()
        val wanted = subscriptions.wanted().filter { it.channel == Channel.QUOTE }
        tracks.keys.retainAll(wanted.map { it.key }.toSet())
        val lagOk = lagMillis in 0..maxLag.toMillis()
        val brokerAlive = status != null && status.connected && status.lastFrameAt?.let { Duration.between(it, now) <= frameAge } == true
        wanted.forEach { feed ->
            val track = tracks[feed.key] ?: return@forEach
            val open = hours.open(feed.key.market)
            val quiet = Duration.between(track.verifiedAt, now) > staleAfter
            when {
                // Closed only once ticks stopped too: a tick is a fact, the calendar can be wrong (e.g. a missing holiday row).
                open == false && quiet && track.state != "CLOSED" -> { writer.state(feed.key, "CLOSED"); change(feed.key, track, "CLOSED") }
                open == true && brokerAlive && lagOk && status?.items?.get(feed) == "ACTIVE" && track.state == "LIVE" -> {
                    track.verifiedAt = now
                    writer.verified(feed.key, now)
                }
                track.state == "LIVE" && quiet -> {
                    writer.state(feed.key, "STALE")
                    change(feed.key, track, "STALE")
                }
            }
        }
    }

    fun state(key: SymbolKey): String? = tracks[key]?.state

    private fun change(key: SymbolKey, track: Track, state: String) {
        log.freshness(key, track.state, state)
        track.state = state
        hub.freshness(key, state)
    }
}
