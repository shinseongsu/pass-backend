package com.pass.support.kafka

import org.springframework.boot.EnvironmentPostProcessor
import org.springframework.boot.SpringApplication
import org.springframework.core.Ordered
import org.springframework.core.env.ConfigurableEnvironment
import org.springframework.core.env.MapPropertySource

/**
 * The Kafka client settings every server shares (01-공통-인프라.md 7.1, 7.4; 아키텍처 R-11). Added last, so a server's
 * application.yaml only writes what differs (e.g. `max-poll-records`, `linger.ms`). Servers without
 * spring-boot-starter-kafka (outbox-only auth, instrument) never read these keys.
 * - Values are envelope JSON strings: String (de)serializers.
 * - Producers: `acks=all` + idempotence; `max.block.ms=1000` so a missing Kafka never stalls a request or the quote path.
 * - Consumers: offsets are committed by the listener container after processing; only committed transactions are read.
 * - Tracing (01 11.2, 10단계): producer and listener observations write and read W3C `traceparent`, so one order is one
 *   trace in Jaeger. Quote topics are left out of tracing by [KafkaTraceFilter] (08 11.5: far too many spans).
 */
class KafkaDefaults : EnvironmentPostProcessor, Ordered {
    override fun getOrder(): Int = Ordered.LOWEST_PRECEDENCE

    override fun postProcessEnvironment(environment: ConfigurableEnvironment, application: SpringApplication) {
        if (!environment.propertySources.contains(NAME)) environment.propertySources.addLast(MapPropertySource(NAME, DEFAULTS))
    }

    companion object {
        const val NAME = "passKafkaDefaults"
        private const val STRING_SER = "org.apache.kafka.common.serialization.StringSerializer"
        private const val STRING_DE = "org.apache.kafka.common.serialization.StringDeserializer"
        val DEFAULTS: Map<String, Any> = mapOf(
            "spring.kafka.bootstrap-servers" to "127.0.0.1:9092",
            "spring.kafka.consumer.key-deserializer" to STRING_DE,
            "spring.kafka.consumer.value-deserializer" to STRING_DE,
            "spring.kafka.consumer.enable-auto-commit" to "false",
            "spring.kafka.consumer.isolation-level" to "read-committed",
            "spring.kafka.producer.key-serializer" to STRING_SER,
            "spring.kafka.producer.value-serializer" to STRING_SER,
            "spring.kafka.producer.acks" to "all",
            "spring.kafka.producer.properties.enable.idempotence" to "true",
            "spring.kafka.producer.properties.max.block.ms" to "1000",
            "spring.kafka.template.observation-enabled" to "true",
            "spring.kafka.listener.observation-enabled" to "true",
        )
    }
}
