package com.pass.market.infrastructure.kafka

import com.pass.contracts.event.MarketQuotePayload
import com.pass.contracts.event.QuoteEventTypes
import com.pass.contracts.event.QuoteTopics
import com.pass.contracts.redis.QuoteVisibility
import com.pass.market.application.port.MarketQuotePublisher
import com.pass.market.application.port.QuoteExtra
import com.pass.market.domain.Quote
import com.pass.support.kafka.EventPublisher

/** `market.quote` (04 7.2): key `{market}:{symbol}`, `aggregateVersion` 0, order by payload `seq` and `tradedAt`. */
class KafkaMarketQuotePublisher(private val publisher: EventPublisher) : MarketQuotePublisher {
    override fun publish(quote: Quote, sourceEventId: String, seq: Long, extra: QuoteExtra, shared: Boolean) {
        val key = quote.key
        val payload = MarketQuotePayload(key.market.name, key.symbol, key.exchange ?: "KRX", quote.currency, quote.price, extra.change,
            extra.changeRate, quote.open, quote.high, quote.low, extra.tradeVolume, quote.volume, extra.tradeAmount,
            quote.tradedAt ?: quote.fetchedAt, null, quote.source, quote.sourceId, "LIVE", null, seq.toString(), sourceEventId,
            quote.eventAt ?: quote.fetchedAt, (if (shared) QuoteVisibility.SHARED else QuoteVisibility.OWNER_ONLY).name, quote.sourceId)
        publisher.publish(QuoteTopics.MARKET_QUOTE, publisher.envelope(QuoteEventTypes.MARKET_QUOTE_UPDATED, key.id, 0, payload, quote.environment))
    }
}
