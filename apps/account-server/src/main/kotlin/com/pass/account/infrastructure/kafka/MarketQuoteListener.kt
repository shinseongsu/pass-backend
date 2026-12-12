package com.pass.account.infrastructure.kafka

import com.pass.account.application.stream.AccountStreamHub
import com.pass.account.application.stream.StreamQuote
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
 * `market.quote` (04 7.2) → account SSE `valuation` (03 6.2, 9-d), group `account.market.quote`, batch, from the latest
 * offset (an old price is no use to an open screen; nothing is stored). Only `state=LIVE` values a source lets the owner
 * see on their own account pass ([OwnAccountQuoteUse]: SHARED, or OWNER_ONLY from KIS — never Toss·KRX), the same rule as
 * the copy's Redis prices. Symbols no open stream holds are skipped before anything else.
 */
class MarketQuoteListener(
    private val reader: EventReader,
    private val hub: AccountStreamHub,
    private val deadLetters: DeadLetters,
    private val ownAccountSources: Map<String, Boolean>,
) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [QuoteTopics.MARKET_QUOTE], batch = "true", properties = ["auto.offset.reset=latest"])
    fun consume(records: List<ConsumerRecord<String, String?>>) {
        if (hub.count() == 0) return
        records.forEach { record ->
            val key = record.key()
            if (key != null && !hub.watching(key.substringBefore(':'), key.substringAfter(':'))) return@forEach
            val quote = try {
                reader.read(record.value(), QuoteTopics.MARKET_QUOTE).envelope.payload as MarketQuotePayload
            } catch (failure: UnreadableEvent) {
                deadLetters.send(record, failure.reason)
                return@forEach
            }
            if (quote.state != "LIVE" || !OwnAccountQuoteUse.allows(quote.sourceId, quote.visibility, ownAccountSources)) return@forEach
            hub.quote(StreamQuote(quote.market, quote.symbol, quote.price, quote.changeRate, quote.visibility == QuoteVisibility.SHARED.name,
                quote.tradedAt))
        }
    }

    companion object {
        const val GROUP = "account.market.quote"
    }
}
