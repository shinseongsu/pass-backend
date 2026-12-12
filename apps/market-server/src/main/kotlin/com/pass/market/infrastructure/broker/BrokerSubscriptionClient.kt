package com.pass.market.infrastructure.broker

import com.pass.contracts.internal.broker.BrokerSubscriptionItem
import com.pass.contracts.internal.broker.BrokerSubscriptionRequest
import com.pass.contracts.internal.broker.BrokerSubscriptionsResponse
import com.pass.market.application.port.BrokerFeedStatus
import com.pass.market.application.port.BrokerSubscriptions
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.SymbolKey
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import com.pass.support.internalapi.put

/** broker-kis realtime list (06 6-7). The whole wanted list each time, so a repeat or a lost call does no harm. */
class BrokerSubscriptionClient(private val broker: InternalClient) : BrokerSubscriptions {
    override fun replace(feeds: List<Feed>): BrokerFeedStatus = status(broker.put<BrokerSubscriptionsResponse>(PATH,
        BrokerSubscriptionRequest("market-server", feeds.map { BrokerSubscriptionItem(it.key.market.name, it.key.exchange, it.key.symbol, it.channel.name) })))

    override fun status(): BrokerFeedStatus = status(broker.get<BrokerSubscriptionsResponse>(PATH))

    private fun status(answer: BrokerSubscriptionsResponse) = BrokerFeedStatus(
        answer.items.mapNotNull { item ->
            val key = SymbolKey.of(item.market, if (item.exchange == null) item.symbol else "${item.exchange}.${item.symbol}") ?: return@mapNotNull null
            val channel = Channel.entries.find { it.name == item.channel } ?: return@mapNotNull null
            Feed(key, channel) to item.status
        }.toMap(),
        answer.connected, answer.lastFrameAt, answer.limit, answer.used,
    )

    private companion object {
        const val PATH = "/internal/v1/broker/subscriptions"
    }
}
