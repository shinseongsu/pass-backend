package com.pass.market.infrastructure.broker

import com.pass.contracts.internal.broker.BrokerOrderBook
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.OrderBookFeed
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.domain.OrderBook
import com.pass.market.domain.PriceStep
import com.pass.market.domain.SymbolKey
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.get
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/**
 * A crypto exchange behind its broker server (06 6-14): the same current price contract as the stock sources, plus
 * `GET /internal/v1/broker/orderbooks/{market}/{symbol}`. Which keys reach it is decided by the source's `markets`
 * setting (`CRYPTO`), so a stock symbol never goes to an exchange and a pair never goes to KIS.
 */
open class CryptoBrokerFeed(broker: InternalClient, sourceId: String, readAs: String) : BrokerQuoteFeed(broker, sourceId, readAs), OrderBookFeed {
    override fun orderBook(key: SymbolKey): OrderBook {
        val answer = call { broker.get<BrokerOrderBook>("/internal/v1/broker/orderbooks/${key.market}/${key.symbol}") }
        if (answer.market != key.market.name || answer.symbol != key.symbol) throw QuoteFeedFailure(FeedFailureKind.UNAVAILABLE, sourceId, "MISMATCH")
        fun steps(levels: List<com.pass.contracts.internal.broker.BrokerPriceLevel>) = call { levels.map { PriceStep(it.priceValue, it.quantityValue) } }
        return OrderBook(key, steps(answer.asks), steps(answer.bids), answer.bookedAt, readAs, sourceId)
    }
}

/**
 * Upbit through broker-upbit-server, public quotes without a key. Upbit Open API 이용약관 제5조 forbids using, copying or
 * distributing the data without permission, so it is shown to other users only if
 * `pass.market.sources.UPBIT.share-with-other-users` is turned on after Dunamu agrees (기본 꺼짐). Read as `UPBIT_REST`.
 */
@Component
class UpbitQuoteFeed(broker: InternalClient) : CryptoBrokerFeed(broker, "UPBIT", "UPBIT_REST") {
    @Autowired
    constructor(clients: InternalClients) : this(clients.forTarget("broker-upbit-server"))
}

/**
 * Bithumb through broker-bithumb-server, public quotes without a key. Bithumb API 이용약관 제6조 forbids handing the
 * data to others, so `pass.market.sources.BITHUMB.share-with-other-users` stays off until Bithumb agrees. Its day
 * values count from KST 0시 (Upbit: UTC 0시), so the change differs between the two. Read as `BITHUMB_REST`.
 */
@Component
class BithumbQuoteFeed(broker: InternalClient) : CryptoBrokerFeed(broker, "BITHUMB", "BITHUMB_REST") {
    @Autowired
    constructor(clients: InternalClients) : this(clients.forTarget("broker-bithumb-server"))
}
