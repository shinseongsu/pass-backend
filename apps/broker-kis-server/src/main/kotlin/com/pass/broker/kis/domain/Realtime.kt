package com.pass.broker.kis.domain

import com.pass.core.Market

/** QUOTE = 체결가 (H0STCNT0), ORDERBOOK = 호가 (H0STASP0). One WebSocket registration each (04 6.3). */
enum class RealtimeChannel { QUOTE, ORDERBOOK }

/** One wanted realtime feed. Domestic symbols have no exchange; overseas carry NAS, NYS or AMS. */
data class RealtimeItem(val market: Market, val exchange: String?, val symbol: String, val channel: RealtimeChannel) {
    /** Paper KIS has no overseas WebSocket (실시간-007·021 모의 미지원), so those are polled over REST (06 6-10-6). */
    val streamable: Boolean get() = market == Market.DOMESTIC

    companion object {
        private val domestic = Regex("Q?[0-9A-Z]{6}")
        private val overseas = Regex("[A-Z0-9][A-Z0-9.\\-]{0,15}")
        private val exchanges = setOf("NAS", "NYS", "AMS")

        /** Null when any part is malformed. */
        fun of(market: String, exchange: String?, symbol: String, channel: String): RealtimeItem? {
            val m = Market.entries.find { it.name == market } ?: return null
            val c = RealtimeChannel.entries.find { it.name == channel } ?: return null
            val code = symbol.trim().uppercase()
            return when (m) {
                Market.DOMESTIC -> if (domestic.matches(code)) RealtimeItem(m, null, code, c) else null
                Market.OVERSEAS -> if (overseas.matches(code) && exchange in exchanges) RealtimeItem(m, exchange, code, c) else null
                // Coins never go to KIS (06 6-14): Upbit's own connection streams them.
                Market.CRYPTO -> null
            }
        }
    }
}

enum class SubscriptionStatus { ACTIVE, PENDING, POLLING, REJECTED_LIMIT, FAILED }

/** What to change so the registrations match the wanted list. */
data class SubscriptionPlan(
    val register: List<RealtimeItem>,
    val unregister: List<RealtimeItem>,
    val keep: List<RealtimeItem>,
    val polling: List<RealtimeItem>,
    val rejected: List<RealtimeItem>,
)

/**
 * Pure diff between the wanted list and what is registered now. The wanted list is in priority order (market sends the
 * most important first), so when it holds more than [limit] streamable items the tail is refused (`REJECTED_LIMIT`).
 */
object SubscriptionPlanner {
    fun plan(wanted: List<RealtimeItem>, registered: Set<RealtimeItem>, limit: Int): SubscriptionPlan {
        val unique = wanted.distinct()
        val streamable = unique.filter { it.streamable }
        val keep = streamable.take(limit.coerceAtLeast(0))
        val keepSet = keep.toSet()
        return SubscriptionPlan(
            register = keep.filter { it !in registered },
            unregister = registered.filter { it !in keepSet },
            keep = keep,
            polling = unique.filter { !it.streamable && it.channel == RealtimeChannel.QUOTE },
            rejected = streamable.drop(keep.size) + unique.filter { !it.streamable && it.channel == RealtimeChannel.ORDERBOOK },
        )
    }
}
