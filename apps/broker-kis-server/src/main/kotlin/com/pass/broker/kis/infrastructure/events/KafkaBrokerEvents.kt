package com.pass.broker.kis.infrastructure.events

import com.pass.broker.kis.application.BrokerEvents
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.BrokerQuotePayload
import com.pass.contracts.event.QuoteEventTypes
import com.pass.contracts.event.QuoteTopics
import com.pass.support.kafka.EventPublisher

/** Sends straight to Kafka without an outbox (06 7장 발행 설정: quotes are dropped on failure, only counted). */
class KafkaBrokerEvents(private val publisher: EventPublisher) : BrokerEvents {
    override fun quote(environment: String, payload: BrokerQuotePayload) {
        val type = if (payload.asks != null || payload.bids != null) QuoteEventTypes.BROKER_ORDERBOOK else QuoteEventTypes.BROKER_TRADE
        val key = QuoteTopics.key(payload.market, if (payload.market == "OVERSEAS") "${payload.exchange}.${payload.symbol}" else payload.symbol)
        publisher.publish(QuoteTopics.BROKER_QUOTE, publisher.envelope(type, key, 0, payload, environment, payload.receivedAt))
    }

    override fun health(environment: String, version: Long, payload: BrokerHealthPayload) {
        val key = "${payload.broker}:${payload.environment}:${payload.component}"
        publisher.publish(QuoteTopics.BROKER_HEALTH, publisher.envelope(QuoteEventTypes.BROKER_HEALTH_CHANGED, key, version, payload, environment))
    }
}
