package com.pass.market

import com.pass.market.application.MarketLog
import com.pass.market.application.StreamChannel
import com.pass.market.application.SubscriptionManager
import com.pass.market.application.port.BrokerFeedStatus
import com.pass.market.application.port.BrokerSubscriptions
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.QuoteWriter
import com.pass.market.domain.Feed
import com.pass.market.domain.OrderBook
import com.pass.market.domain.Quote
import com.pass.market.domain.SubscriptionBook
import com.pass.market.domain.SymbolKey
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

class MutableClock(var now: Instant) : Clock() {
    override fun getZone(): ZoneId = ZoneOffset.UTC
    override fun withZone(zone: ZoneId?) = this
    override fun instant() = now
}

class FakeBroker : BrokerSubscriptions {
    val sent = mutableListOf<List<Feed>>()
    var status: (Feed) -> String = { "ACTIVE" }
    var connected = true
    var lastFrameAt: Instant? = null
    override fun replace(feeds: List<Feed>) = BrokerFeedStatus(feeds.associateWith(status), connected, lastFrameAt, 40, feeds.size).also { sent += feeds }
    override fun status() = BrokerFeedStatus((sent.lastOrNull() ?: emptyList()).associateWith(status), connected, lastFrameAt, 40, 0)
}

class MemoryStore : QuoteStore, QuoteWriter {
    val quotes = mutableMapOf<SymbolKey, Quote>()
    val shared = mutableMapOf<SymbolKey, Boolean>()
    val states = mutableMapOf<SymbolKey, String>()
    val verified = mutableMapOf<SymbolKey, Instant>()
    override fun latest(key: SymbolKey) = quotes[key]?.copy(state = states[key])
    override fun save(quote: Quote, shared: Boolean) { quotes[quote.key] = quote; this.shared[quote.key] = shared }
    override fun saveIfNewer(quote: Quote, shared: Boolean): Boolean {
        val old = quotes[quote.key]
        if (old?.tradedAt != null && quote.tradedAt != null && quote.tradedAt!! < old.tradedAt) return false
        save(quote, shared); states[quote.key] = "LIVE"; return true
    }
    override fun verified(key: SymbolKey, at: Instant) { verified[key] = at }
    override fun state(key: SymbolKey, state: String) { states[key] = state }
    override fun saveOrderBook(book: OrderBook) {}
}

class RecordingChannel : StreamChannel {
    val events = mutableListOf<Triple<String?, String?, Map<String, Any?>?>>()
    var open = true
    override fun send(id: String?, event: String?, data: Map<String, Any?>?, comment: String?): Boolean { if (open) events += Triple(id, event ?: comment, data); return open }
    override fun retry(millis: Long) = open
    override fun close() { open = false }
    fun named(name: String) = events.filter { it.second == name }
}

fun manager(broker: FakeBroker, clock: Clock, open: Boolean? = true) =
    SubscriptionManager(SubscriptionBook(Duration.ofSeconds(30)), broker, { open }, true, Duration.ofSeconds(30), clock, MarketLog())
