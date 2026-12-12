package com.pass.support.kafka

import io.micrometer.observation.Observation
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.slf4j.MDC
import org.springframework.kafka.support.micrometer.KafkaRecordReceiverContext
import org.springframework.kafka.support.micrometer.KafkaRecordSenderContext

/** 10단계 tracing (01 11.2, 08 11.5): the outbox row's `traceparent` and the quote-topic filter. */
class KafkaTracingTest {
    private val trace = "4bf92f3577b34da6a3ce929d0e0e4736"

    @Test
    fun `the outbox traceparent continues the writing span, or keeps the trace ID with a fresh span`() {
        MDC.put("traceId", trace)
        MDC.put("spanId", "00f067aa0ba902b7")
        try {
            assertThat(OutboxWriter.traceparent(trace)).isEqualTo("00-$trace-00f067aa0ba902b7-01")
            MDC.remove("spanId")
            assertThat(OutboxWriter.traceparent(trace)).matches("00-$trace-[0-9a-f]{16}-01")
            assertThat(OutboxWriter.traceparent(null)).isNull()
        } finally {
            MDC.clear()
        }
    }

    @Test
    fun `quote topics are not traced, order and execution topics are`() {
        val filter = KafkaTraceFilter()
        fun received(topic: String) = KafkaRecordReceiverContext(ConsumerRecord(topic, 0, 0L, "k", "v"), "l", "c", "g") { "cluster" }
        fun sent(topic: String) = KafkaRecordSenderContext(ProducerRecord(topic, "k", "v"), "t") { "cluster" }
        assertThat(filter.test("spring.kafka.listener", received("market.quote"))).isFalse()
        assertThat(filter.test("spring.kafka.template", sent("broker.quote"))).isFalse()
        assertThat(filter.test("spring.kafka.listener", received("broker.execution"))).isTrue()
        assertThat(filter.test("spring.kafka.template", sent("trade.order-event"))).isTrue()
        assertThat(filter.test("http.server.requests", Observation.Context())).isTrue()
    }
}
