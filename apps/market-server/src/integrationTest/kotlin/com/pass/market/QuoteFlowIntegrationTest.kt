package com.pass.market

import com.pass.contracts.ContractExamples
import com.pass.contracts.redis.MarketQuoteFields
import com.pass.market.infrastructure.kafka.BrokerQuoteListener
import java.time.Duration
import java.util.Properties
import org.apache.kafka.clients.consumer.KafkaConsumer
import org.apache.kafka.clients.producer.KafkaProducer
import org.apache.kafka.clients.producer.ProducerRecord
import org.apache.kafka.common.serialization.StringDeserializer
import org.apache.kafka.common.serialization.StringSerializer
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.kafka.config.KafkaListenerEndpointRegistry
import org.springframework.test.context.ActiveProfiles
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.kafka.KafkaContainer
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * broker.quote → Redis → market.quote on real Kafka 4.4 and Redis 8 (04 12장 통합). The input is the shared contract
 * example; the output must have exactly the fields of the `market.quote.updated` example. Also checks that the listener
 * runs on a virtual thread (01 3.6 확인 필요) and that a broken message goes to `broker.quote.dlq`.
 */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(properties = ["pass.env.enabled=false", "spring.data.redis.username=", "spring.data.redis.password=",
    "spring.kafka.consumer.properties.auto.offset.reset=earliest", "pass.market.sources.KIS.share-with-other-users=false"])
class QuoteFlowIntegrationTest {
    companion object {
        @Container @ServiceConnection @JvmStatic
        val kafka = KafkaContainer("apache/kafka:4.4.0")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)
    }

    @Autowired lateinit var redisTemplate: StringRedisTemplate
    @Autowired lateinit var listener: BrokerQuoteListener
    @Autowired lateinit var registry: KafkaListenerEndpointRegistry
    private val mapper = JsonMapper.builder().findAndAddModules().build()

    private fun fields(node: JsonNode, prefix: String = ""): Set<String> = node.properties().flatMap { (key, value) ->
        if (value.isObject) fields(value, "$prefix$key.") else setOf("$prefix$key")
    }.toSet()

    private fun client(group: String) = Properties().apply {
        put("bootstrap.servers", kafka.bootstrapServers); put("group.id", group); put("auto.offset.reset", "earliest")
        put("key.deserializer", StringDeserializer::class.java.name); put("value.deserializer", StringDeserializer::class.java.name)
        put("key.serializer", StringSerializer::class.java.name); put("value.serializer", StringSerializer::class.java.name)
    }

    @Test
    fun `a broker trade reaches Redis and market_quote, a broken message reaches the DLQ`() {
        await().atMost(Duration.ofSeconds(30)).until { registry.getListenerContainer(BrokerQuoteListener.GROUP)?.assignedPartitions?.isNotEmpty() == true }
        KafkaProducer<String, String>(client("test")).use { producer ->
            producer.send(ProducerRecord("broker.quote", "DOMESTIC:005930", ContractExamples.event("broker.quote.trade", 1))).get()
            producer.send(ProducerRecord("broker.quote", "DOMESTIC:005930", "{not json")).get()
        }
        await().atMost(Duration.ofSeconds(30)).until { redisTemplate.hasKey("market:quote:DOMESTIC:005930") }
        val stored = redisTemplate.opsForHash<String, String>().entries("market:quote:DOMESTIC:005930")
        assertThat(stored[MarketQuoteFields.PRICE]).isEqualTo("71900")
        assertThat(stored[MarketQuoteFields.PREV_CLOSE]).isEqualTo("72000")
        assertThat(stored[MarketQuoteFields.VISIBILITY]).isEqualTo("OWNER_ONLY")
        assertThat(stored[MarketQuoteFields.SOURCE]).isEqualTo("KIS_WS")
        assertThat(stored[MarketQuoteFields.TRADED_AT]).isEqualTo("2026-12-09T00:33:54.000Z")
        assertThat(redisTemplate.getExpire("market:quote:DOMESTIC:005930")).isGreaterThan(3 * 86400L - 60)
        assertThat(listener.lastThreadVirtual).isTrue()

        KafkaConsumer<String, String>(client("check")).use { consumer ->
            consumer.subscribe(listOf("market.quote", "broker.quote.dlq"))
            val seen = mutableMapOf<String, String>()
            await().atMost(Duration.ofSeconds(30)).until { consumer.poll(Duration.ofMillis(500)).forEach { seen[it.topic()] = it.value() }; seen.size == 2 }
            val out = mapper.readTree(seen["market.quote"])
            assertThat(fields(out)).isEqualTo(fields(mapper.readTree(ContractExamples.event("market.quote.updated", 1))))
            assertThat(out["payload"]["sourceEventId"].asString()).isEqualTo("01a25c00-0000-7000-8000-000000000010")
            assertThat(seen["broker.quote.dlq"]).isEqualTo("{not json")
        }
    }
}
