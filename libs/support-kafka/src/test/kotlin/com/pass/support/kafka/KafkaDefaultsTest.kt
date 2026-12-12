package com.pass.support.kafka

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.SpringApplication
import org.springframework.core.env.MapPropertySource
import org.springframework.core.env.StandardEnvironment

/** 아키텍처 R-11: shared Kafka settings come from one place, and a server's own value still wins. */
class KafkaDefaultsTest {
    @Test
    fun `defaults fill missing keys and never override a server's own setting`() {
        val environment = StandardEnvironment()
        environment.propertySources.addFirst(MapPropertySource("app", mapOf("spring.kafka.producer.properties.max.block.ms" to "250")))
        KafkaDefaults().postProcessEnvironment(environment, SpringApplication())
        KafkaDefaults().postProcessEnvironment(environment, SpringApplication())
        assertThat(environment.getProperty("spring.kafka.producer.acks")).isEqualTo("all")
        assertThat(environment.getProperty("spring.kafka.consumer.enable-auto-commit")).isEqualTo("false")
        assertThat(environment.getProperty("spring.kafka.consumer.isolation-level")).isEqualTo("read-committed")
        assertThat(environment.getProperty("spring.kafka.producer.properties.enable.idempotence")).isEqualTo("true")
        assertThat(environment.getProperty("spring.kafka.producer.properties.max.block.ms")).isEqualTo("250")
        assertThat(environment.propertySources.count { it.name == KafkaDefaults.NAME }).isEqualTo(1)
    }
}
