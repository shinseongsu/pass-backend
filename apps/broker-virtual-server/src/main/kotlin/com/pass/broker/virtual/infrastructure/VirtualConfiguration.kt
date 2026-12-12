package com.pass.broker.virtual.infrastructure

import com.pass.broker.virtual.application.FillEngine
import com.pass.broker.virtual.application.VirtualSettings
import com.pass.broker.virtual.application.port.MarketHours
import com.pass.broker.virtual.application.port.QuoteBook
import com.pass.broker.virtual.domain.FeeSchedule
import com.pass.broker.virtual.domain.Money
import com.pass.broker.virtual.infrastructure.instrument.InstrumentMarketHours
import com.pass.broker.virtual.infrastructure.instrument.MemoryQuoteBook
import com.pass.broker.virtual.infrastructure.kafka.MarketQuoteListener
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.core.Market
import com.pass.support.internalapi.InternalClients
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import org.apache.kafka.common.TopicPartition
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.util.backoff.ExponentialBackOff
import com.pass.support.kafka.UnreadableEvent

/** `pass.broker-virtual.*` (application.yaml). Account terms are settings, not code (09 8장 6번·14장, 결정 B3·B5·B6). */
@ConfigurationProperties("pass.broker-virtual")
data class VirtualProperties(
    val provisional: Boolean = false,
    val openingCash: Map<Market, BigDecimal> = emptyMap(),
    /** B5: `fees.<시장>.<유형>` (STOCK, ETF, ETN, CRYPTO). */
    val fees: Map<Market, Map<String, Fee>> = emptyMap(),
    val settlement: String = "IMMEDIATE",
    val marketOrderBufferRate: BigDecimal = BigDecimal("0.05"),
    val quoteMaxAge: Duration = Duration.ofSeconds(10),
    val requireRegularSession: Boolean = true,
    /** 출처마다 "본인 잔고·체결 계산에 써도 됨" (사용자 결정 2026-12-09). */
    val ownAccountQuoteSources: Map<String, Boolean> = OwnAccountQuoteUse.DEFAULTS,
    /** 19-d C-4: per market, the only sources a fill may use (CRYPTO: [UPBIT]). */
    val fillSources: Map<Market, Set<String>> = emptyMap(),
    /** 19-d: smallest order per market (CRYPTO 5000, Upbit KRW market). */
    val minOrderAmount: Map<Market, BigDecimal> = emptyMap(),
) {
    data class Fee(val commissionRate: BigDecimal = BigDecimal.ZERO, val sellTaxRate: BigDecimal = BigDecimal.ZERO)
}

@Configuration
@EnableScheduling
@EnableConfigurationProperties(VirtualProperties::class)
class VirtualConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun virtualSettings(p: VirtualProperties) = VirtualSettings(p.provisional, p.openingCash,
        // The coin account keeps 8 decimals of KRW (C-6); stock accounts round to won and cents as before.
        p.fees.mapValues { (market, types) ->
            types.mapValues { (_, fee) -> FeeSchedule(fee.commissionRate, fee.sellTaxRate, Money.scale(market).takeIf { market == Market.CRYPTO }) }
        },
        p.settlement, p.marketOrderBufferRate, p.quoteMaxAge, p.requireRegularSession, p.fillSources, p.minOrderAmount)

    @Bean
    fun marketHours(clients: InternalClients, clock: Clock): MarketHours = InstrumentMarketHours(clients.forTarget("instrument-server"), clock)

    @Bean
    fun quoteBook(): QuoteBook = MemoryQuoteBook()

    @Bean
    fun marketQuoteListener(reader: EventReader, engine: FillEngine, kafka: KafkaTemplate<String, String>, p: VirtualProperties) =
        MarketQuoteListener(reader, engine, DeadLetters(kafka, MarketQuoteListener.GROUP), p.ownAccountQuoteSources)

    /**
     * Record listeners (`auth.user`): retry in place 1s, 2s, 4s, then `<topic>.dlq` without exception text (01 7.4).
     * An unreadable event goes to the DLQ at once.
     */
    @Bean
    fun kafkaErrorHandler(kafka: KafkaTemplate<String, String>): DefaultErrorHandler {
        val recoverer = DeadLetterPublishingRecoverer(kafka) { record, _ -> TopicPartition("${record.topic()}.dlq", -1) }
        recoverer.excludeHeader(DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_MSG,
            DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_STACKTRACE)
        val backOff = ExponentialBackOff(1_000, 2.0).apply { maxAttempts = 3 }
        return DefaultErrorHandler(recoverer, backOff).apply { addNotRetryableExceptions(UnreadableEvent::class.java) }
    }
}
