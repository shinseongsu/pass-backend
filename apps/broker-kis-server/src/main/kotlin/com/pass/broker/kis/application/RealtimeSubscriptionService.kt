package com.pass.broker.kis.application

import com.pass.broker.kis.domain.RealtimeChannel
import com.pass.broker.kis.domain.RealtimeItem
import com.pass.broker.kis.domain.SubscriptionPlanner
import com.pass.broker.kis.domain.SubscriptionStatus
import com.pass.contracts.event.BrokerQuotePayload
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerSubscriptionRequest
import com.pass.contracts.internal.broker.BrokerSubscriptionResult
import com.pass.contracts.internal.broker.BrokerSubscriptionsResponse
import com.pass.core.Market
import java.util.concurrent.atomic.AtomicLong

/**
 * Realtime subscriptions as one wanted list (06-증권사-연결.md 6-7): market-server PUTs the whole list, this service
 * registers and unregisters only the difference on the KIS WebSocket, and re-registers everything after a reconnect
 * (6-10-5). Overseas items have no paper WebSocket and are polled by [OverseasQuotePoller].
 */
class RealtimeSubscriptionService(
    private val connection: RealtimeConnection,
    private val events: BrokerEvents,
    private val health: RealtimeHealth,
    private val log: RealtimeLog,
    private val limit: Int,
) : RealtimeSink {
    private class Registration(var status: SubscriptionStatus, var reason: String? = null, var sentOn: Long = -1)

    private val registrations = LinkedHashMap<RealtimeItem, Registration>()
    private var wanted: List<RealtimeItem> = emptyList()
    private var polling: List<RealtimeItem> = emptyList()
    private var rejected: Map<RealtimeItem, String> = emptyMap()
    private val sequence = AtomicLong()

    init {
        connection.attach(this)
    }

    @Synchronized
    fun replace(request: BrokerSubscriptionRequest): BrokerSubscriptionsResponse {
        val items = request.items.map { RealtimeItem.of(it.market, it.exchange, it.symbol, it.channel) ?: throw BrokerFailure(BrokerErrorCode.INVALID_SYMBOL) }
        val plan = SubscriptionPlanner.plan(items, registrations.keys, limit)
        plan.unregister.forEach { item ->
            registrations.remove(item)
            connection.send(item.channel, item.symbol, register = false)
            log.subscription(item, "broker.subscription.removed", null)
        }
        plan.register.forEach { item ->
            val reg = Registration(SubscriptionStatus.PENDING)
            registrations[item] = reg
            sendRegistration(item, reg)
            log.subscription(item, "broker.subscription.added", null)
        }
        wanted = items.distinct()
        polling = plan.polling
        rejected = plan.rejected.associateWith { if (it.streamable) "LIMIT" else "UNSUPPORTED_IN_ENVIRONMENT" }
        plan.rejected.forEach { log.subscription(it, "broker.subscription.rejected", rejected[it]) }
        return status()
    }

    @Synchronized
    fun status(): BrokerSubscriptionsResponse {
        val results = wanted.map { item ->
            val reg = registrations[item]
            val (status, reason) = when {
                reg != null -> reg.status to reg.reason
                item in polling -> SubscriptionStatus.POLLING to "NO_PAPER_WEBSOCKET"
                else -> (if (rejected[item] == "LIMIT") SubscriptionStatus.REJECTED_LIMIT else SubscriptionStatus.FAILED) to rejected[item]
            }
            BrokerSubscriptionResult(item.market.name, item.exchange, item.symbol, item.channel.name, status.name, reason)
        }
        return BrokerSubscriptionsResponse(results, limit, registrations.size, connection.connected, connection.lastFrameAt)
    }

    @Synchronized
    fun pollingItems(): List<RealtimeItem> = polling.toList()

    /** Sends every registration not yet sent on the current session (each once per session: no duplicate register). */
    @Synchronized
    override fun connected() {
        val stale = registrations.filter { it.value.sentOn != connection.generation }
        stale.forEach { (item, reg) -> reg.status = SubscriptionStatus.PENDING; sendRegistration(item, reg) }
        log.state("broker.realtime.resubscribed", "success", stale.size)
        health.changed(up = true, reason = null)
    }

    @Synchronized
    override fun disconnected(reason: String) {
        registrations.values.forEach { it.status = SubscriptionStatus.PENDING; it.reason = reason }
        health.changed(up = false, reason = reason)
    }

    @Synchronized
    override fun answered(channel: RealtimeChannel, symbol: String, ok: Boolean, unsubscribed: Boolean, code: String?) {
        if (unsubscribed) return
        val entry = registrations.entries.find { it.key.channel == channel && it.key.symbol == symbol } ?: return
        entry.value.status = if (ok) SubscriptionStatus.ACTIVE else SubscriptionStatus.FAILED
        entry.value.reason = if (ok) null else code ?: "REFUSED"
        if (!ok) log.subscription(entry.key, "broker.subscription.refused", entry.value.reason)
    }

    private fun sendRegistration(item: RealtimeItem, reg: Registration) {
        if (connection.send(item.channel, item.symbol, register = true)) {
            reg.sentOn = connection.generation
            reg.reason = null
        } else {
            reg.reason = "NOT_CONNECTED"
        }
    }

    override fun received(payload: BrokerQuotePayload) {
        events.quote(ENVIRONMENT_FOR[payload.market] ?: return, payload.copy(sequence = sequence.incrementAndGet()))
    }

    /** Next number for a polled quote, shared with streamed ones so `sequence` grows per connection (06 7-1). */
    fun nextSequence(): Long = sequence.incrementAndGet()

    private companion object {
        val ENVIRONMENT_FOR = mapOf(Market.DOMESTIC.name to "kr-demo", Market.OVERSEAS.name to "us-demo")
    }
}
