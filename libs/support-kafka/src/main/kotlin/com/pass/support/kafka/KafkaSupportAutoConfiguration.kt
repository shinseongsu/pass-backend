package com.pass.support.kafka

import javax.sql.DataSource
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.AutoConfiguration
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.core.KafkaTemplate
import tools.jackson.databind.json.JsonMapper

@AutoConfiguration(afterName = [
    "org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration",
    "org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration",
])
@EnableConfigurationProperties(EventTableCleanupProperties::class)
class KafkaSupportAutoConfiguration {
    /** Servers with a database get an outbox writer; its rows carry the server name as the producer. */
    @Bean
    @ConditionalOnBean(DataSource::class)
    fun outboxWriter(dataSource: DataSource, mapper: JsonMapper, @Value("\${spring.application.name}") producer: String) =
        OutboxWriter(JdbcClient.create(dataSource), mapper, producer)

    /** 01 4.4·J-4: only when the server lists its tables in `pass.kafka.cleanup.tables`. */
    @Bean
    @ConditionalOnBean(DataSource::class)
    @ConditionalOnProperty("pass.kafka.cleanup.tables[0]")
    fun eventTableCleanup(dataSource: DataSource, settings: EventTableCleanupProperties) =
        EventTableCleanup(JdbcClient.create(dataSource), settings, java.time.Clock.systemUTC())

    @Bean
    @ConditionalOnMissingBean
    fun eventReader(mapper: JsonMapper) = EventReader(mapper)

    /** Only in servers that added spring-boot-starter-kafka (KafkaTemplate on the class path and as a bean). */
    @Configuration(proxyBeanMethods = false)
    @ConditionalOnClass(name = ["org.springframework.kafka.core.KafkaTemplate"])
    class Direct {
        @Bean
        @ConditionalOnBean(KafkaTemplate::class)
        @ConditionalOnMissingBean
        fun eventPublisher(kafka: KafkaTemplate<String, String>, mapper: JsonMapper, @Value("\${spring.application.name}") producer: String) =
            EventPublisher(kafka, mapper, producer)

        @Bean
        fun kafkaTraceFilter() = KafkaTraceFilter()
    }
}
