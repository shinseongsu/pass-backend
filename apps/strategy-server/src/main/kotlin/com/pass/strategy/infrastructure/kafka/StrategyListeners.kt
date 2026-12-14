package com.pass.strategy.infrastructure.kafka

import com.pass.contracts.event.KillSwitchPayload
import com.pass.contracts.event.MarketQuotePayload
import com.pass.contracts.event.QuoteTopics
import com.pass.contracts.event.RiskTopics
import com.pass.contracts.event.TradeOrderPayload
import com.pass.contracts.event.TradeTopics
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.strategy.application.KillSwitchState
import com.pass.strategy.application.LiveQuote
import com.pass.strategy.application.OrderEventApplier
import com.pass.strategy.application.QuoteEvaluator
import com.pass.strategy.application.StrategyLog
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.UnreadableEvent
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

/**
 * `market.quote` (07 A7), group `strategy.market.quote`, batches from the latest offset: old prices never judge. Only
 * `state=LIVE` values from a source allowed for the owner's own account ([OwnAccountQuoteUse]: SHARED, KIS, Upbit,
 * Bithumb — never Toss or KRX); per batch the highest `seq` per symbol. Made in StrategyConfiguration (its DLQ sender).
 */
class MarketQuoteListener(private val reader: EventReader, private val evaluator: QuoteEvaluator, private val deadLetters: DeadLetters) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [QuoteTopics.MARKET_QUOTE], batch = "true", properties = ["auto.offset.reset=latest"])
    fun consume(records: List<ConsumerRecord<String, String?>>) {
        val quotes = records.mapNotNull { record ->
            try {
                val quote = reader.read(record.value(), QuoteTopics.MARKET_QUOTE).envelope.payload as MarketQuotePayload
                if (quote.state != "LIVE" || !OwnAccountQuoteUse.allows(quote.sourceId, quote.visibility, OwnAccountQuoteUse.DEFAULTS)) null
                else (quote.seq.toLongOrNull() ?: 0L) to LiveQuote(quote.market, quote.symbol, quote.price, quote.changeRate, quote.tradedAt,
                    quote.sourceId ?: quote.source)
            } catch (failure: UnreadableEvent) {
                deadLetters.send(record, failure.reason)
                null
            }
        }
        evaluator.onQuotes(quotes.groupBy { it.second.market to it.second.symbol }.values.map { group -> group.maxBy { it.first }.second })
    }

    companion object {
        const val GROUP = "strategy.market.quote"
    }
}

/** `risk.kill-switch` changes after start-up ([KillSwitchBootstrap] read the topic to its end first). */
@Component
class KillSwitchListener(private val reader: EventReader, private val state: KillSwitchState, private val log: StrategyLog) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [RiskTopics.KILL_SWITCH], properties = ["auto.offset.reset=latest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val payload = reader.read(record.value(), RiskTopics.KILL_SWITCH).envelope.payload as KillSwitchPayload
        state.update(payload.scope, payload.version, payload.state == "ON")
        log.info("strategy.killswitch.changed", "scope" to payload.scope, "state" to payload.state, "version" to payload.version)
    }

    companion object {
        const val GROUP = "strategy.risk.kill-switch"
    }
}

/** `trade.order-event` → signal order columns (07 A7). Unreadable → `trade.order-event.dlq` (configuration). */
@Component
class OrderEventListener(private val reader: EventReader, private val applier: OrderEventApplier) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [TradeTopics.ORDER_EVENT], properties = ["auto.offset.reset=latest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), TradeTopics.ORDER_EVENT).envelope
        applier.apply(envelope.payload as TradeOrderPayload, envelope.aggregateVersion)
    }

    companion object {
        const val GROUP = "strategy.trade.order-event"
    }
}

/**
 * T-3: `auth.user` withdrawn → the user's strategies are turned off (`WITHDRAWN`) and leave the lease. Read from the
 * earliest offset with its own group: turning off twice changes nothing. Unreadable → `auth.user.dlq` (configuration).
 */
@Component
class AuthUserListener(private val reader: EventReader, private val strategies: com.pass.strategy.application.StrategyService) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [com.pass.contracts.event.AuthTopics.USER], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val payload = reader.read(record.value(), com.pass.contracts.event.AuthTopics.USER).envelope.payload as com.pass.contracts.event.AuthUserPayload
        if (payload.type == com.pass.contracts.event.UserEventType.WITHDRAWN) strategies.withdrawn(payload.userId)
    }

    companion object {
        const val GROUP = "strategy.auth.user"
    }
}

/**
 * 07 A7 권리락일: `corporate-action.schedule` → split days ([com.pass.strategy.application.PriceJumpDays]). Read from the
 * earliest offset with its own group: the version check drops events already applied. Unreadable → `corporate-action.schedule.dlq`.
 */
@Component
class CorporateActionListener(private val reader: EventReader, private val jumps: com.pass.strategy.application.PriceJumpDays) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [com.pass.contracts.event.CorporateActionTopics.SCHEDULE],
        properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), com.pass.contracts.event.CorporateActionTopics.SCHEDULE).envelope
        jumps.onSchedule(envelope.payload as com.pass.contracts.event.CorporateActionSchedulePayload, envelope.aggregateVersion)
    }

    companion object {
        const val GROUP = "strategy.corporate-action.schedule"
    }
}
