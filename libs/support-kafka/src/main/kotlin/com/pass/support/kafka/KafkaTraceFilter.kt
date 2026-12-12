package com.pass.support.kafka

import io.micrometer.observation.Observation
import io.micrometer.observation.ObservationPredicate
import org.springframework.kafka.support.micrometer.KafkaRecordReceiverContext
import org.springframework.kafka.support.micrometer.KafkaRecordSenderContext

/**
 * Keeps quote traffic out of tracing (08 11.5 "`market.quote` 구독 스팬은 표본 추출에서 뺀다"): every quote would otherwise
 * be a span in every server that reads it. Order, execution and account events stay traced.
 */
class KafkaTraceFilter : ObservationPredicate {
    override fun test(name: String, context: Observation.Context): Boolean = when (context) {
        is KafkaRecordReceiverContext -> context.source !in UNTRACED
        is KafkaRecordSenderContext -> context.destination !in UNTRACED
        else -> true
    }

    companion object {
        val UNTRACED = setOf("market.quote", "broker.quote", "broker.quote.orderbook")
    }
}
