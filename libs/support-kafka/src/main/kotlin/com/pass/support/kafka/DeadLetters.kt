package com.pass.support.kafka

import com.pass.support.logging.field
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.apache.kafka.clients.producer.ProducerRecord
import org.slf4j.LoggerFactory
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.support.KafkaHeaders

/**
 * Puts a message that can never be processed on `<topic>.dlq` with the same key (01 7.3, 7.4). Headers carry the
 * original topic, partition, offset, consumer group and the reason; never the exception message or stack (secrets).
 * Used by batch listeners (quotes), where the record-level error handler does not apply. Logs once a minute per topic.
 */
class DeadLetters(private val kafka: KafkaTemplate<String, String>, private val group: String) {
    private val log = LoggerFactory.getLogger("kafka.dlq")
    private val lastLog = ConcurrentHashMap<String, Long>()

    fun send(record: ConsumerRecord<String, String?>, reason: String) {
        val out = ProducerRecord<String, String>("${record.topic()}.dlq", null, record.key(), record.value())
        fun header(name: String, value: String) = out.headers().add(name, value.toByteArray(StandardCharsets.UTF_8))
        header(KafkaHeaders.DLT_ORIGINAL_TOPIC, record.topic())
        header(KafkaHeaders.DLT_ORIGINAL_PARTITION, record.partition().toString())
        header(KafkaHeaders.DLT_ORIGINAL_OFFSET, record.offset().toString())
        header(KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP, group)
        header(KafkaHeaders.DLT_EXCEPTION_FQCN, UnreadableEvent::class.java.name)
        header("pass-dlq-reason", reason)
        try {
            kafka.send(out)
        } catch (_: RuntimeException) {
            // The DLQ is best effort for quotes; the count in the log below still shows the drop.
        }
        val now = System.currentTimeMillis()
        if ((lastLog[record.topic()] ?: 0) + 60_000 > now) return
        lastLog[record.topic()] = now
        log.atWarn().field("event", "kafka.dead-letter").field("result", "dropped").field("topic", record.topic())
            .field("reason", reason).field("group", group).log("kafka.dead-letter")
    }
}
