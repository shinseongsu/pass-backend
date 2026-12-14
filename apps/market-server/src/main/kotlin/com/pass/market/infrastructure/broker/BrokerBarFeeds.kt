package com.pass.market.infrastructure.broker

import com.pass.contracts.internal.broker.BrokerBars
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.PriceBar
import com.pass.market.application.BarFeed
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.domain.SymbolKey
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.get
import java.time.LocalDate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/** A broker server's `GET /internal/v1/broker/bars/{market}/{symbol}` (06 6-6 봉). Same contract for KIS and Upbit. */
open class BrokerBarFeed(private val broker: InternalClient, final override val sourceId: String) : BarFeed {
    override fun bars(key: SymbolKey, interval: String, from: LocalDate, to: LocalDate): Pair<String, List<PriceBar>> {
        val query = mapOf("interval" to interval, "from" to from.toString(), "to" to to.toString(), "exchange" to key.exchange)
        val answer = try {
            broker.get<BrokerBars>("/internal/v1/broker/bars/${key.market}/${key.symbol}", query)
        } catch (failure: InternalCallFailure) {
            val code = BrokerErrorCode.fromCode(failure.problem?.code)
            val kind = if (code == BrokerErrorCode.INVALID_SYMBOL) FeedFailureKind.NOT_FOUND else FeedFailureKind.UNAVAILABLE
            throw QuoteFeedFailure(kind, sourceId, code?.name ?: failure.kind.name)
        } catch (failure: RuntimeException) {
            throw QuoteFeedFailure(FeedFailureKind.UNAVAILABLE, sourceId, failure.javaClass.simpleName)
        }
        if (answer.market != key.market.name || answer.symbol != key.symbol || answer.interval != interval) {
            throw QuoteFeedFailure(FeedFailureKind.UNAVAILABLE, sourceId, "MISMATCH")
        }
        return answer.currency.name to answer.bars.sortedBy { it.openAt }
    }
}

/** KIS daily bars through broker-kis-server (paper connection, 수정주가). */
@Component
class KisBarFeed(broker: InternalClient) : BrokerBarFeed(broker, "KIS") {
    @Autowired
    constructor(clients: InternalClients) : this(clients.forTarget("broker-kis-bars"))
}

/** Upbit day and minute candles through broker-upbit-server (public, no key). */
@Component
class UpbitBarFeed(broker: InternalClient) : BrokerBarFeed(broker, "UPBIT") {
    @Autowired
    constructor(clients: InternalClients) : this(clients.forTarget("broker-upbit-bars"))
}
