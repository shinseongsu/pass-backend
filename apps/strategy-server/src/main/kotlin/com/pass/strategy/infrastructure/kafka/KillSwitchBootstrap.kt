package com.pass.strategy.infrastructure.kafka

import com.pass.contracts.event.KillSwitchPayload
import com.pass.contracts.event.RiskTopics
import com.pass.strategy.application.KillSwitchState
import com.pass.strategy.application.StrategyLog
import com.pass.support.kafka.EventReader
import java.time.Duration
import org.apache.kafka.clients.consumer.ConsumerConfig
import org.apache.kafka.common.TopicPartition
import org.springframework.kafka.core.ConsumerFactory

/**
 * Reads `risk.kill-switch` (compacted) from the beginning to its current end once at start-up (07 A7): until then the
 * state is unknown and strategies do nothing. No group offsets are committed. Fails → the caller tries again in 30 s.
 */
class KillSwitchBootstrap(
    private val consumers: ConsumerFactory<String, String>,
    private val reader: EventReader,
    private val state: KillSwitchState,
    private val log: StrategyLog,
) {
    fun readAll() {
        val overrides = java.util.Properties().apply {
            put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, "false")
            put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest")
        }
        consumers.createConsumer("strategy.kill-switch.boot", null, null, overrides).use { consumer ->
            val partitions = consumer.partitionsFor(RiskTopics.KILL_SWITCH, Duration.ofSeconds(10)).orEmpty()
                .map { TopicPartition(it.topic(), it.partition()) }
            consumer.assign(partitions)
            consumer.seekToBeginning(partitions)
            val end = consumer.endOffsets(partitions, Duration.ofSeconds(10))
            var read = 0
            val deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos()
            while (partitions.any { consumer.position(it) < (end[it] ?: 0) }) {
                check(System.nanoTime() < deadline) { "kill switch topic not read in time" }
                consumer.poll(Duration.ofMillis(500)).forEach { record ->
                    val payload = runCatching { reader.read(record.value(), RiskTopics.KILL_SWITCH).envelope.payload as KillSwitchPayload }.getOrNull()
                    if (payload != null) state.update(payload.scope, payload.version, payload.state == "ON")
                    read++
                }
            }
            state.markKnown()
            log.info("strategy.killswitch.loaded", "count" to read, "blocks" to state.blocks())
        }
    }
}
