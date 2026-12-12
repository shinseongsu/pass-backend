package com.pass.notification.infrastructure

import com.pass.notification.application.CleanupService
import com.pass.notification.application.NotificationLog
import com.pass.notification.application.NotificationService
import com.pass.notification.application.port.ChannelSender
import com.pass.notification.application.port.DeliveryStore
import com.pass.notification.domain.Channel
import com.pass.notification.infrastructure.channel.OperatorSender
import io.micrometer.core.instrument.MeterRegistry
import java.time.Clock
import java.time.Duration
import org.apache.kafka.common.TopicPartition
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.client.SimpleClientHttpRequestFactory
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.util.backoff.ExponentialBackOff
import org.springframework.web.client.RestClient

/**
 * `pass.notification.*` (application.yaml). [slackWebhookUrl] = `PASS_NOTIFY_SLACK_WEBHOOK_URL` (01 부록 C, a secret in
 * backend/.env); without it operator messages go to the log. [grafanaWebhookToken] = `PASS_GRAFANA_WEBHOOK_TOKEN`.
 */
@ConfigurationProperties("pass.notification")
data class NotificationProperties(
    val slackWebhookUrl: String = "",
    val grafanaWebhookToken: String = "",
    val retryBatch: Int = 100,
    /** 사용자 결정: 발송 기록 90일 (07 B4). */
    val keep: Duration = Duration.ofDays(90),
)

@Configuration
@EnableScheduling
@EnableConfigurationProperties(NotificationProperties::class)
class NotificationConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    /** Operators' channel: SLACK when a Slack incoming-webhook URL is configured, otherwise LOG (local development). */
    @Bean
    fun operatorSender(properties: NotificationProperties): ChannelSender = OperatorSender(
        properties.slackWebhookUrl.takeIf(::isSlackWebhook)?.let { url ->
            RestClient.builder().baseUrl(url).requestFactory(SimpleClientHttpRequestFactory().apply {
                setConnectTimeout(Duration.ofSeconds(2))
                setReadTimeout(Duration.ofSeconds(5))
            }).build()
        },
    )

    @Bean
    fun notificationService(store: DeliveryStore, sender: ChannelSender, properties: NotificationProperties, clock: Clock, log: NotificationLog,
                            meters: MeterRegistry): NotificationService {
        val channel = if (isSlackWebhook(properties.slackWebhookUrl)) Channel.SLACK else Channel.LOG
        log.info("notification.channel.configured", "operatorChannel" to channel.name)
        return NotificationService(store, sender, channel, clock, log, meters)
    }

    private fun isSlackWebhook(url: String) = url.startsWith("https://hooks.slack.com/")

    /** 종목 이름 (결정 A4) from instrument-server, signed internal call. */
    @Bean
    fun instrumentNames(clients: com.pass.support.internalapi.InternalClients, clock: Clock): com.pass.notification.application.port.InstrumentNames =
        com.pass.notification.infrastructure.instrument.InstrumentNameClient(clients.forTarget("instrument-server"), clock)

    @Bean
    fun webhookToken(properties: NotificationProperties) = com.pass.notification.application.WebhookToken(properties.grafanaWebhookToken)

    @Bean
    fun cleanupService(store: DeliveryStore, properties: NotificationProperties, clock: Clock, log: NotificationLog) =
        CleanupService(store, properties.keep, clock, log)

    /** Listeners: retry in place 1s, 2s, 4s, then `<topic>.dlq` without exception text (01 7.4). Unreadable = DLQ at once. */
    @Bean
    fun kafkaErrorHandler(kafka: KafkaTemplate<String, String>): DefaultErrorHandler {
        val recoverer = DeadLetterPublishingRecoverer(kafka) { record, _ -> TopicPartition("${record.topic()}.dlq", -1) }
        recoverer.excludeHeader(DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_MSG,
            DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_STACKTRACE)
        val backOff = ExponentialBackOff(1_000, 2.0).apply { maxAttempts = 3 }
        return DefaultErrorHandler(recoverer, backOff).apply { addNotRetryableExceptions(com.pass.support.kafka.UnreadableEvent::class.java) }
    }
}
