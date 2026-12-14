package com.pass.data.flink.infrastructure

import java.nio.charset.StandardCharsets
import java.util.regex.Pattern
import org.apache.flink.api.common.typeinfo.TypeInformation
import org.apache.flink.connector.kafka.source.KafkaSource
import org.apache.flink.connector.kafka.source.enumerator.initializer.OffsetsInitializer
import org.apache.flink.connector.kafka.source.reader.deserializer.KafkaRecordDeserializationSchema
import org.apache.flink.util.Collector
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.consumer.OffsetResetStrategy

/** One Kafka record as text with where and when it was written. */
data class RawRecord(val topic: String, val timestamp: Long, val value: String?)

/**
 * Kafka sources of the jobs (08 7.2). Consumer groups start with `data-` so Grafana tells them from the servers'
 * groups. First start: [fromEarliest] or the latest offset (08 7.3); afterwards the checkpoint, or the offsets the
 * group committed at its last checkpoint when a job is submitted again.
 */
object KafkaInput {
    fun source(settings: JobSettings, group: String, topics: List<String>, fromEarliest: Boolean = false): KafkaSource<RawRecord> =
        builder(settings, group, fromEarliest).setTopics(topics).build()

    fun pattern(settings: JobSettings, group: String, pattern: String): KafkaSource<RawRecord> =
        builder(settings, group, false).setTopicPattern(Pattern.compile(pattern))
            .setProperty("partition.discovery.interval.ms", "60000").build()

    private fun builder(settings: JobSettings, group: String, fromEarliest: Boolean) = KafkaSource.builder<RawRecord>()
        .setBootstrapServers(settings.kafkaBootstrap)
        .setGroupId("data-flink-$group")
        .setClientIdPrefix("data-flink-$group")
        .setStartingOffsets(OffsetsInitializer.committedOffsets(if (fromEarliest) OffsetResetStrategy.EARLIEST else OffsetResetStrategy.LATEST))
        .setProperty("commit.offsets.on.checkpoint", "true")
        .setDeserializer(RawDeserializer)

    private object RawDeserializer : KafkaRecordDeserializationSchema<RawRecord> {
        private fun readResolve(): Any = RawDeserializer

        override fun deserialize(record: ConsumerRecord<ByteArray?, ByteArray?>, out: Collector<RawRecord>) {
            out.collect(RawRecord(record.topic(), record.timestamp(), record.value()?.toString(StandardCharsets.UTF_8)))
        }

        override fun getProducedType(): TypeInformation<RawRecord> = TypeInformation.of(RawRecord::class.java)
    }
}
