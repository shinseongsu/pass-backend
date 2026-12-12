package com.pass.market.domain

import java.time.Duration
import java.time.Instant

/** Who keeps a feed alive (04 3장 Holder). Strategies and pre-market preparation come with stage 11 and 6-1. */
data class Holder(val type: Type, val id: String) {
    enum class Type { VIEWER, STRATEGY, PREP }
}

/** One wanted feed: a symbol on one channel. */
data class Feed(val key: SymbolKey, val channel: Channel)

/**
 * Holders per feed with the 30-second release grace (04 6.4, 사용자 결정 4): a feed whose last holder left stays wanted
 * for [grace], so moving between screens does not unregister and register again. Pure; the caller passes the time.
 */
class SubscriptionBook(private val grace: Duration) {
    private val holders = LinkedHashMap<Feed, MutableSet<Holder>>()
    private val released = HashMap<Feed, Instant>()

    /** Replaces everything [holder] holds. Returns true when the wanted set changed. */
    fun replace(holder: Holder, feeds: Collection<Feed>, now: Instant): Boolean {
        val before = wanted(now)
        holders.entries.forEach { (feed, set) -> if (set.remove(holder) && set.isEmpty()) released[feed] = now }
        feeds.forEach { feed -> holders.getOrPut(feed) { LinkedHashSet() }.add(holder); released.remove(feed) }
        holders.entries.removeIf { it.value.isEmpty() }
        return wanted(now) != before
    }

    /** Feeds with a holder, then released feeds still inside the grace. Strategy-held feeds first (04 6.4 우선순위). */
    fun wanted(now: Instant): List<Feed> {
        val held = holders.entries.sortedBy { (_, set) -> if (set.any { it.type == Holder.Type.STRATEGY }) 0 else if (set.any { it.type == Holder.Type.VIEWER }) 1 else 2 }
            .map { it.key }
        val grace = released.filter { (feed, at) -> feed !in holders && Duration.between(at, now) < grace }.keys
        return held + grace.sortedBy { it.key.id }
    }

    /** Drops released feeds whose grace is over. Returns true when that changed the wanted set. */
    fun expire(now: Instant): Boolean {
        val gone = released.filter { (_, at) -> Duration.between(at, now) >= grace }.keys
        gone.forEach { released.remove(it) }
        return gone.isNotEmpty()
    }

    fun holdersOf(feed: Feed): Set<Holder> = holders[feed].orEmpty()
}
