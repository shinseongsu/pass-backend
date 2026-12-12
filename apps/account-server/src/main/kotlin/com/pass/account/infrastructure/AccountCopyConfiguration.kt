package com.pass.account.infrastructure

import com.pass.account.application.copy.CopyLog
import com.pass.account.application.copy.CopySync
import com.pass.account.application.port.LivePrices
import com.pass.account.domain.copy.ReadMode
import com.pass.account.infrastructure.instrument.InstrumentReference
import com.pass.account.infrastructure.redis.RedisLivePrices
import com.pass.account.infrastructure.redis.RedisSummaryCache
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.support.internalapi.InternalClients
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.UnreadableEvent
import com.pass.account.application.stream.AccountStreamHub
import com.pass.account.infrastructure.kafka.MarketQuoteListener
import java.time.Clock
import java.time.Duration
import java.time.LocalTime
import org.apache.kafka.common.TopicPartition
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import org.springframework.util.backoff.ExponentialBackOff

/** `pass.account.*` (application.yaml, 03 13장 9단계). */
@ConfigurationProperties("pass.account")
data class AccountProperties(
    /** DIRECT → COMPARE (이중 조회 비교) → COPY. Rolling back is this one setting. */
    val readMode: ReadMode = ReadMode.COMPARE,
    /** 출처마다 "본인 잔고·체결 계산에 써도 됨" (사용자 결정 2026-12-09, 04 2-1 뜻 ③). */
    val ownAccountQuoteSources: Map<String, Boolean> = OwnAccountQuoteUse.DEFAULTS,
    /** Accounts reconciled per run of the job (03 9.2). */
    val reconcileBatch: Int = 200,
    val reconcileInterval: Duration = Duration.ofMinutes(2),
    /**
     * 장 마감 30분 뒤 (03 9.2·9.3), market local time: KRX closes 15:30, US 16:00 New York. Coins have no close: the day
     * (KST, C-7) is closed at 23:55 Seoul, so tomorrow's "오늘 손익" starts from it.
     */
    val eodAfter: Map<String, LocalTime> = mapOf("DOMESTIC" to LocalTime.of(16, 0), "OVERSEAS" to LocalTime.of(16, 30),
        "CRYPTO" to LocalTime.of(23, 55)),
    /** `processed_event` kept this long (01 4.4: 35일). */
    val processedEventKeep: Duration = Duration.ofDays(35),
    /**
     * 가짜 사본 줄 정리 (결정 C3): open copy lines unchanged this long are asked about one by one, [orphanBatch] per run every
     * [orphanInterval]. Well past trade's own settling of SENDING·UNKNOWN orders (5 minutes, 05 9-0).
     */
    val orphanAfter: Duration = Duration.ofHours(1),
    val orphanInterval: Duration = Duration.ofMinutes(30),
    val orphanBatch: Int = 100,
    /** KIS 키 주인 user IDs for `/api/account` (C1). Empty = nobody. */
    val brokerKeyOwners: Set<String> = emptySet(),
)

@Configuration
@EnableScheduling
@EnableConfigurationProperties(AccountProperties::class)
class AccountCopyConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun brokerKeyOwners(properties: AccountProperties) = com.pass.account.application.BrokerKeyOwners(properties.brokerKeyOwners)

    @Bean
    fun accountAlarms() = com.pass.account.application.AccountAlarms()

    /** `pass_account_reconcile_drifting_accounts`, `pass_account_eod_failed_accounts_total` (08 11.2 이름 규칙, 꼬리표 없음). */
    @Bean
    fun accountAlarmMeters(registry: io.micrometer.core.instrument.MeterRegistry, alarms: com.pass.account.application.AccountAlarms): Any {
        io.micrometer.core.instrument.Gauge.builder("pass.account.reconcile.drifting.accounts") { alarms.driftingAccounts.get().toDouble() }
            .description("Accounts whose copy was fixed 3 reconciles in a row").register(registry)
        io.micrometer.core.instrument.FunctionCounter.builder("pass.account.eod.failed.accounts", alarms) { it.eodFailedAccounts.get().toDouble() }
            .description("Accounts the end-of-day run could not reconcile").register(registry)
        return alarms
    }

    @Bean
    fun instrumentReference(clients: InternalClients) = InstrumentReference(clients.forTarget("instrument-server"))

    @Bean
    fun marketQuoteListener(reader: EventReader, hub: AccountStreamHub, kafka: KafkaTemplate<String, String>, properties: AccountProperties) =
        MarketQuoteListener(reader, hub, DeadLetters(kafka, MarketQuoteListener.GROUP), properties.ownAccountQuoteSources)

    @Bean
    fun summaryCache(redis: StringRedisTemplate, json: tools.jackson.databind.json.JsonMapper, log: CopyLog) = RedisSummaryCache(redis, json, log)

    @Bean
    fun livePrices(redis: StringRedisTemplate, properties: AccountProperties, log: CopyLog): LivePrices =
        RedisLivePrices(redis, properties.ownAccountQuoteSources, log)

    /** Listeners: retry in place 1s, 2s, 4s, then `<topic>.dlq` without exception text (01 7.4). Unreadable = DLQ at once. */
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
 * Copy reconciliation (03 9.2): every 2 minutes (사용자 결정, 03 14장 4번) the accounts that changed since their last
 * reconcile, or are STALE, are compared with broker-virtual and fixed. A server-side scheduled job, not Temporal — the same
 * choice as broker-virtual's ledger check (05 9장, 아키텍처 E-1): one server, idempotent, nothing to resume.
 */
@Component
class ReconcileJob(
    private val sync: CopySync,
    private val properties: AccountProperties,
    private val log: CopyLog,
    private val store: com.pass.account.application.port.CopyStore,
    private val alarms: com.pass.account.application.AccountAlarms,
) {
    @Scheduled(fixedDelayString = "\${pass.account.reconcile-interval:2m}", initialDelayString = "\${pass.account.reconcile-interval:2m}")
    fun run() {
        val count = try { sync.reconcile(properties.reconcileBatch) } catch (failure: RuntimeException) {
            log.warn("account.reconcile.failed", "errorClass" to failure.javaClass.simpleName); return
        }
        if (count > 0) log.info("account.reconcile.done", "accounts" to count)
        // 3번 연속 차이 (아키텍처 F-7): the gauge Grafana alerts on (08 11.4). A failing count keeps the last value.
        try {
            val drifting = store.driftingAccounts(com.pass.account.application.AccountAlarms.DRIFT_STREAK)
            if (drifting > alarms.driftingAccounts.getAndSet(drifting)) log.warn("account.reconcile.drift-streak", "accounts" to drifting)
        } catch (failure: RuntimeException) {
            log.warn("account.reconcile.drift-count-failed", "errorClass" to failure.javaClass.simpleName)
        }
    }
}
