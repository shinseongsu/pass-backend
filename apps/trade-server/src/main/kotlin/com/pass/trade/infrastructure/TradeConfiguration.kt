package com.pass.trade.infrastructure

import com.pass.support.internalapi.InternalClients
import com.pass.support.kafka.UnreadableEvent
import com.pass.trade.application.RecoveryService
import com.pass.trade.application.TradeLog
import com.pass.trade.application.TradeReadiness
import com.pass.trade.application.TradeSettings
import com.pass.trade.infrastructure.broker.VirtualBrokerClient
import com.pass.trade.infrastructure.instrument.InstrumentTypeClient
import com.pass.trade.infrastructure.risk.RiskClient
import java.time.Clock
import java.time.Duration
import org.apache.kafka.common.TopicPartition
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.util.backoff.ExponentialBackOff

@ConfigurationProperties("pass.trade")
data class TradeProperties(
    val notSentRetryDelay: Duration = Duration.ofMillis(300),
    val stuckAfter: Duration = Duration.ofSeconds(60),
    val absentAfter: Duration = Duration.ofMinutes(5),
    val attentionAfter: Duration = Duration.ofMinutes(30),
)

@Configuration
@EnableScheduling
@EnableConfigurationProperties(TradeProperties::class)
class TradeConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun tradeSettings(p: TradeProperties) = TradeSettings(p.notSentRetryDelay, p.stuckAfter, p.absentAfter, p.attentionAfter)

    /** 05 9-1 30분 attention until the notification server exists (10단계): Prometheus scrapes this gauge. */
    @Bean
    fun overdueUnknownGauge(registry: io.micrometer.core.instrument.MeterRegistry, recovery: com.pass.trade.application.RecoveryService) =
        io.micrometer.core.instrument.Gauge.builder("pass.trade.orders.unknown.overdue") { recovery.overdueUnknown.get().toDouble() }
            .description("Orders still UNKNOWN after pass.trade.attention-after (05 9-1)").register(registry)

    @Bean
    fun riskClient(clients: InternalClients) = RiskClient(clients.forTarget("risk-server"))

    @Bean
    fun instrumentTypes(clients: InternalClients) = InstrumentTypeClient(clients.forTarget("instrument-server"))

    @Bean
    fun virtualBrokerClient(clients: InternalClients) = VirtualBrokerClient(clients.forTarget("broker-virtual-server"))

    /** Record listeners: retry 1s, 2s, 4s, then `<topic>.dlq` without exception text (01 7.4). Unreadable → DLQ at once. */
    @Bean
    fun kafkaErrorHandler(kafka: KafkaTemplate<String, String>): DefaultErrorHandler {
        val recoverer = DeadLetterPublishingRecoverer(kafka) { record, _ -> TopicPartition("${record.topic()}.dlq", -1) }
        recoverer.excludeHeader(DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_MSG,
            DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_STACKTRACE)
        val backOff = ExponentialBackOff(1_000, 2.0).apply { maxAttempts = 3 }
        return DefaultErrorHandler(recoverer, backOff).apply { addNotRetryableExceptions(UnreadableEvent::class.java) }
    }
}

/**
 * 05 9-0: orders wait (503) until the start-up recovery is done; then the 1-minute watch and the UNKNOWN confirmation
 * keep running. `pass.trade.recovery.enabled=false` (tests) leaves the schedule off and marks ready at once.
 */
@Component
class RecoverySchedule(
    private val recovery: RecoveryService,
    private val readiness: TradeReadiness,
    private val log: TradeLog,
    @org.springframework.beans.factory.annotation.Value("\${pass.trade.recovery.enabled:true}") private val enabled: Boolean,
) {
    @EventListener(ApplicationReadyEvent::class)
    fun atStart() {
        if (enabled) recovery.recover(startup = true)
        readiness.markReady()
        log.info("order.recovery.done", "result" to "ready")
    }

    @Scheduled(fixedDelayString = "\${pass.trade.watch-interval:60s}", initialDelayString = "\${pass.trade.watch-interval:60s}")
    fun watch() { if (enabled) recovery.recover(startup = false) }

    @Scheduled(fixedDelayString = "\${pass.trade.confirm-interval:5s}", initialDelayString = "\${pass.trade.confirm-interval:5s}")
    fun confirm() { if (enabled) recovery.confirmUnknown() }
}
