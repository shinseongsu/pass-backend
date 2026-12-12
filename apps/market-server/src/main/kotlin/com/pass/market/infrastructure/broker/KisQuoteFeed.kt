package com.pass.market.infrastructure.broker

import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.QuoteFeed
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.domain.Quote
import com.pass.market.domain.SymbolKey
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.get
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/**
 * A quote source behind a broker server's `GET /internal/v1/broker/quotes/{market}/{symbol}` (06 6-6). Every broker
 * server answers the same `BrokerQuote` contract, so one adapter serves KIS and Toss; only the names differ.
 */
open class BrokerQuoteFeed(protected val broker: InternalClient, final override val sourceId: String, protected val readAs: String) : QuoteFeed {
    override fun fetch(key: SymbolKey): Quote {
        val answer = call { broker.get<BrokerQuote>("/internal/v1/broker/quotes/${key.market}/${key.symbol}", mapOf("exchange" to key.exchange)) }
        if (answer.market != key.market.name || answer.symbol != key.symbol) throw QuoteFeedFailure(FeedFailureKind.UNAVAILABLE, sourceId, "MISMATCH")
        return Quote(key, answer.currency.name, answer.price, answer.prevClose, answer.open, answer.high, answer.low, answer.volume,
            sourceId, readAs, answer.fetchedAt)
    }

    protected fun <T> call(block: () -> T): T = try {
        block()
    } catch (failure: InternalCallFailure) {
        val code = BrokerErrorCode.fromCode(failure.problem?.code)
        // Only "no such symbol" is NOT_FOUND. BROKER_REJECTED can be a rate limit or token problem, so it is an
        // unavailable source and the next source is asked (아키텍처 점검 N-5).
        val kind = if (code == BrokerErrorCode.INVALID_SYMBOL) FeedFailureKind.NOT_FOUND else FeedFailureKind.UNAVAILABLE
        throw QuoteFeedFailure(kind, sourceId, code?.name ?: failure.kind.name)
    } catch (failure: RuntimeException) {
        // Anything else (an unreadable body, a client bug) is this source failing, so the next source is asked
        // (보안 점검 2회차 메모: only InternalCallFailure was caught before).
        throw QuoteFeedFailure(FeedFailureKind.UNAVAILABLE, sourceId, failure.javaClass.simpleName)
    }
}

/** KIS through broker-kis-server, which alone holds the KIS keys. Paper connection only. Read as `KIS_REST`. */
@Component
class KisQuoteFeed(broker: InternalClient) : BrokerQuoteFeed(broker, "KIS", "KIS_REST") {
    @Autowired
    constructor(clients: InternalClients) : this(clients.forTarget("broker-kis-server"))
}

/**
 * Toss through broker-toss-server (06 6-13). Price only: Toss gives no base price, so change and rate stay empty.
 * Shown to other users only if `pass.market.sources.TOSS.share-with-other-users` is turned on (기본 꺼짐).
 */
@Component
class TossQuoteFeed(broker: InternalClient) : BrokerQuoteFeed(broker, "TOSS", "TOSS_REST") {
    @Autowired
    constructor(clients: InternalClients) : this(clients.forTarget("broker-toss-server"))
}
