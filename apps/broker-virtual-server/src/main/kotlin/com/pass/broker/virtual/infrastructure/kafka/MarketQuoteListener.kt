package com.pass.broker.virtual.infrastructure.kafka

import com.pass.broker.virtual.application.FillEngine
import com.pass.broker.virtual.domain.TradePrice
import com.pass.contracts.event.MarketQuotePayload
import com.pass.contracts.event.QuoteTopics
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.contracts.redis.QuoteVisibility
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.UnreadableEvent
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener

/**
 * `market.quote` (04 7.2), group `broker-virtual.market.quote`, batch, from the latest offset: old prices never fill.
 * Only `state=LIVE` values count (09 8장 2번); per batch the last price per symbol (higher `seq` = newer, 04 7.2 R-2).
 * Only prices a source lets us use for the owner's own fills and balance pass (사용자 결정 2026-12-09, [OwnAccountQuoteUse]:
 * SHARED, or OWNER_ONLY from a source switched on in [ownAccountSources] — KIS yes, Toss·KRX no). Others are dropped here,
 * so they neither fill an order nor value a holding.
 */
class MarketQuoteListener(
    private val reader: EventReader,
    private val engine: FillEngine,
    private val deadLetters: DeadLetters,
    private val ownAccountSources: Map<String, Boolean>,
) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [QuoteTopics.MARKET_QUOTE], batch = "true",
        properties = ["auto.offset.reset=latest"])
    fun consume(records: List<ConsumerRecord<String, String?>>) {
        val prices = records.mapNotNull { record ->
            try {
                val envelope = reader.read(record.value(), QuoteTopics.MARKET_QUOTE).envelope
                val quote = envelope.payload as MarketQuotePayload
                if (quote.state != "LIVE" || !OwnAccountQuoteUse.allows(quote.sourceId, quote.visibility, ownAccountSources)) null
                else quote.seq.toLongOrNull()?.let { it to TradePrice(quote.market, quote.symbol, quote.price, quote.tradedAt, envelope.eventId,
                    shared = quote.visibility == QuoteVisibility.SHARED.name, sourceId = quote.sourceId) }
            } catch (failure: UnreadableEvent) {
                deadLetters.send(record, failure.reason)
                null
            }
        }
        val latest = prices.groupBy { it.second.market to it.second.symbol }.values.map { group -> group.maxBy { it.first }.second }
        engine.onTrades(latest)
    }

    companion object {
        const val GROUP = "broker-virtual.market.quote"
    }
}
