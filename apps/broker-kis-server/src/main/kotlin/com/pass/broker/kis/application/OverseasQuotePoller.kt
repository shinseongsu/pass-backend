package com.pass.broker.kis.application

import com.pass.contracts.event.BrokerQuotePayload
import com.pass.core.InvestEnvironment

/**
 * us-demo has no WebSocket on paper (06 6-10-6), so wanted overseas items are read one at a time over REST
 * (해외주식 현재체결가 HHDFS00000300) and sent as `broker.quote` with delivery POLLING. One symbol per [poll] call; the
 * caller decides the pace, and KIS paper calls are queued 1 second apart in client-kis anyway.
 */
class OverseasQuotePoller(
    private val subscriptions: RealtimeSubscriptionService,
    private val gateway: BrokerGateway,
    private val events: BrokerEvents,
    private val log: RealtimeLog,
) {
    private var next = 0

    fun poll() {
        val items = subscriptions.pollingItems()
        if (items.isEmpty()) return
        val item = items[next++ % items.size]
        try {
            val quote = gateway.quote(InvestEnvironment.US_DEMO, item.exchange, item.symbol)
            val change = quote.prevClose?.let { quote.price - it }
            val rate = quote.prevClose?.takeIf { it.signum() > 0 }?.let { change!!.multiply(java.math.BigDecimal(100)).divide(it, 2, java.math.RoundingMode.HALF_UP) }
            // KIS current-price REST gives no exchange time (06 6-6); the moment it was read stands in for it.
            events.quote(InvestEnvironment.US_DEMO.id, BrokerQuotePayload("KIS", "OVERSEAS", item.exchange ?: return, item.symbol, "POLLING",
                "PAPER", quote.price, change, rate, null, quote.volume, null, null, quote.fetchedAt, quote.fetchedAt, false,
                subscriptions.nextSequence(), quote.open, quote.high, quote.low, null))
        } catch (failure: BrokerFailure) {
            log.subscription(item, "broker.poll.failed", failure.code.name)
        }
    }
}
