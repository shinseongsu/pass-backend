package com.pass.risk.infrastructure

import com.pass.core.Market
import com.pass.risk.application.RiskLog
import com.pass.risk.application.RiskSettings
import com.pass.risk.application.port.AccountSnapshots
import com.pass.risk.application.port.QuoteReader
import com.pass.risk.application.port.ReferenceData
import com.pass.risk.domain.RiskLimits
import com.pass.risk.domain.StrategyLimits
import com.pass.risk.infrastructure.account.AccountSnapshotReader
import com.pass.risk.infrastructure.instrument.InstrumentReference
import com.pass.risk.infrastructure.redis.RedisQuoteReader
import com.pass.support.internalapi.InternalClients
import com.pass.support.kafka.UnreadableEvent
import java.math.BigDecimal
import java.time.Clock
import org.apache.kafka.common.TopicPartition
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.json.JsonMapper
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.TransactionDefinition
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.util.backoff.ExponentialBackOff

/** `pass.risk.*` (application.yaml). Limit defaults are 임시값 (05 6-7, 14장 8번; 기획 제안 P-09 검토 대기). */
@ConfigurationProperties("pass.risk")
data class RiskProperties(
    val provisional: Boolean = true,
    val requireRegularSession: Boolean = true,
    val defaultLimits: Map<Market, Limits> = emptyMap(),
    val strategyLimits: Strategy = Strategy(),
) {
    /** 05 6-7 STRATEGY 범위 (임시값, T-2 사용자 결정 2026-12-13): 1회 50만 원, 하루 20건, 하루 매수 250만 원 — 계좌 값의 절반. */
    data class Strategy(
        val maxOrderAmountKrw: BigDecimal = BigDecimal("500000"),
        val maxDailyOrderCount: Int = 20,
        val maxDailyBuyAmountKrw: BigDecimal = BigDecimal("2500000"),
    )

    data class Limits(
        val maxOrderAmountKrw: BigDecimal = BigDecimal.ZERO,
        val maxOrderQty: BigDecimal = BigDecimal.ZERO,
        val maxDailyOrderCount: Int = 0,
        val maxDailyBuyAmountKrw: BigDecimal = BigDecimal.ZERO,
        val maxPriceDeviationPct: BigDecimal = BigDecimal.ZERO,
        val quoteMaxAgeSeconds: Long = 10,
        val marketOrderBufferPct: BigDecimal = BigDecimal("5"),
        val abnormalRepeatCount: Int = 5,
        val abnormalRepeatWindowSeconds: Long = 60,
        val maxDailyLossKrw: BigDecimal = BigDecimal("300000"),
        val maxPositionWeightPct: BigDecimal = BigDecimal("30"),
        val snapshotMaxAgeMinutes: Long = 5,
        /** 19-d: the smallest order, KRW (coins 5,000원); 0 = none. */
        val minOrderAmountKrw: BigDecimal = BigDecimal.ZERO,
        /** 19-d C-8: the 5% price check refuses only the costly side (buy above, sell below). */
        val priceDeviationOneSided: Boolean = false,
    )
}

@Configuration
@EnableConfigurationProperties(RiskProperties::class)
class RiskConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun riskSettings(p: RiskProperties) = RiskSettings(p.provisional, p.defaultLimits.mapValues { (_, l) ->
        RiskLimits(l.maxOrderAmountKrw, l.maxOrderQty, l.maxDailyOrderCount, l.maxDailyBuyAmountKrw, l.maxPriceDeviationPct,
            l.quoteMaxAgeSeconds, l.marketOrderBufferPct, l.abnormalRepeatCount, l.abnormalRepeatWindowSeconds, l.maxDailyLossKrw,
            l.maxPositionWeightPct, l.snapshotMaxAgeMinutes, l.minOrderAmountKrw, l.priceDeviationOneSided)
    }, p.requireRegularSession, p.strategyLimits.let { StrategyLimits(it.maxOrderAmountKrw, it.maxDailyOrderCount, it.maxDailyBuyAmountKrw) })

    @Bean
    fun quoteReader(redis: StringRedisTemplate, log: RiskLog): QuoteReader = RedisQuoteReader(redis, log)

    @Bean
    fun referenceData(clients: InternalClients, clock: Clock): ReferenceData = InstrumentReference(clients.forTarget("instrument-server"), clock)

    @Bean
    fun accountSnapshots(clients: InternalClients, jdbc: JdbcClient, json: JsonMapper, log: RiskLog, clock: Clock): AccountSnapshots =
        AccountSnapshotReader(clients.forTarget("account-server"), jdbc, json, log, clock)

    /** Checks run READ COMMITTED and serialize on row locks (05 6-8). */
    @Bean
    fun transactionTemplate(manager: PlatformTransactionManager) = TransactionTemplate(manager).apply {
        isolationLevel = TransactionDefinition.ISOLATION_READ_COMMITTED
    }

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
