package com.pass.data.flink.infrastructure

import com.pass.data.flink.domain.DataAlert
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.UUID
import org.apache.flink.connector.base.DeliveryGuarantee
import org.apache.flink.connector.kafka.sink.KafkaRecordSerializationSchema
import org.apache.flink.connector.kafka.sink.KafkaSink
import org.apache.kafka.clients.producer.ProducerRecord
import tools.jackson.databind.json.JsonMapper
import tools.jackson.databind.node.ObjectNode

/**
 * `data.alert` (08 7.1): key = dedupeKey, value = the standard envelope. At least once, no Kafka transactions (an alert
 * must not wait for the next checkpoint); a repeat has the same eventId and version, so receivers drop it.
 */
object AlertOutput {
    const val TOPIC = "data.alert"
    private val mapper = JsonMapper.builder().build()

    fun sink(settings: JobSettings, job: String): KafkaSink<DataAlert> = KafkaSink.builder<DataAlert>()
        .setBootstrapServers(settings.kafkaBootstrap)
        .setDeliveryGuarantee(DeliveryGuarantee.AT_LEAST_ONCE)
        .setProperty("client.id", "data-flink-$job-alert")
        .setProperty("linger.ms", "0")
        .setRecordSerializer(Serializer)
        .build()

    /** Same alert state and version → same eventId (a name-based UUID), so a resend is a duplicate by eventId too. */
    fun envelope(alert: DataAlert): String = mapper.createObjectNode().apply {
        put("eventId", UUID.nameUUIDFromBytes("${alert.dedupeKey}:${alert.state}:${alert.version}".toByteArray()).toString())
        put("eventType", if (alert.firing) "data.alert.fired" else "data.alert.resolved")
        put("schemaVersion", 1)
        put("aggregateId", alert.dedupeKey)
        put("aggregateVersion", alert.version)
        put("occurredAt", Instant.ofEpochMilli(alert.occurredAt).toString())
        put("producer", alert.producer)
        putNull("environment")
        putNull("traceId")
        set("payload", payload(alert))
    }.toString()

    private fun payload(a: DataAlert): ObjectNode = mapper.createObjectNode().apply {
        put("alertType", a.type.name); put("severity", if (a.firing) a.type.severity else "INFO"); put("state", a.state)
        put("dedupeKey", a.dedupeKey)
        putObject("subject").apply {
            put("broker", a.subject.broker); put("market", a.subject.market); put("symbol", a.subject.symbol)
            put("pipeline", a.subject.pipeline); put("topic", a.subject.topic); put("strategy", a.subject.strategy)
        }
        putObject("observed").apply {
            put("value", a.observed.value); put("threshold", a.observed.threshold); put("unit", a.observed.unit)
            put("windowStart", Instant.ofEpochMilli(a.observed.windowStart).toString())
            put("windowEnd", Instant.ofEpochMilli(a.observed.windowEnd).toString())
        }
        put("message", a.message)
        put("firstSeenAt", Instant.ofEpochMilli(a.firstSeenAt).toString())
        put("runbook", DataAlert.RUNBOOK)
    }

    private object Serializer : KafkaRecordSerializationSchema<DataAlert> {
        private fun readResolve(): Any = Serializer

        override fun serialize(element: DataAlert, context: KafkaRecordSerializationSchema.KafkaSinkContext?, timestamp: Long?) =
            ProducerRecord(TOPIC, element.dedupeKey.toByteArray(StandardCharsets.UTF_8), envelope(element).toByteArray(StandardCharsets.UTF_8))
    }
}
