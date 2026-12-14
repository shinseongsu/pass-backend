package com.pass.strategy.infrastructure

import com.pass.strategy.application.KillSwitchState
import com.pass.strategy.application.QuoteEvaluator
import com.pass.strategy.application.StrategyLog
import com.pass.strategy.application.StrategySettings
import com.pass.strategy.application.port.MarketLease
import com.pass.strategy.application.port.MarketSessions
import com.pass.strategy.application.port.StepUpCheck
import com.pass.strategy.application.port.TradeOrders
import com.pass.strategy.application.port.VirtualAccounts
import com.pass.strategy.infrastructure.clients.AuthStepUpClient
import com.pass.strategy.infrastructure.clients.InstrumentSessions
import com.pass.strategy.infrastructure.clients.MarketLeaseClient
import com.pass.strategy.infrastructure.clients.TradeOrderClient
import com.pass.strategy.infrastructure.clients.VirtualAccountClient
import com.pass.strategy.infrastructure.kafka.KillSwitchBootstrap
import com.pass.strategy.infrastructure.kafka.MarketQuoteListener
import com.pass.support.internalapi.InternalClients
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.UnreadableEvent
import java.time.Clock
import java.time.Duration
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import org.apache.kafka.common.TopicPartition
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.core.ConsumerFactory
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer
import org.springframework.kafka.listener.DefaultErrorHandler
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.util.backoff.ExponentialBackOff

/** `pass.strategy.*` (application.yaml, 07 A). Values are settings, not environment variables (사용자 결정 E-10). */
@ConfigurationProperties("pass.strategy")
data class StrategyProperties(
    val quoteMaxAge: Duration = Duration.ofSeconds(3),
    val maxSignalsPerStrategyMinute: Int = 5,
    val maxSignalsPerUserMinute: Int = 20,
    val maxPerUser: Int = 20,
    val barSize: Duration = Duration.ofMinutes(1),
    val resendWithin: Duration = Duration.ofMinutes(2),
    val regularBuy: RegularBuy = RegularBuy(),
    val leaseEvery: Duration = Duration.ofSeconds(20),
    val leaseSeconds: Long = 60,
    val signalKeep: Duration = Duration.ofDays(365),
    val temporal: Temporal = Temporal(),
    val backtest: Backtest = Backtest(),
    val priceCondition: PriceCondition = PriceCondition(),
) {
    /** 07 A15-5. */
    data class Backtest(val maxRunning: Int = 4, val maxOpenPerUser: Int = 1, val maxPerUserDay: Int = 30, val keepPerUser: Int = 30)

    data class RegularBuy(val requireSession: Boolean = true)

    data class PriceCondition(val requireSession: Boolean = true)

    /** 01 부록 C PASS_TEMPORAL_ADDRESS / PASS_TEMPORAL_NAMESPACE, like instrument-server. */
    data class Temporal(val enabled: Boolean = true, val address: String = "127.0.0.1:7233", val namespace: String = "pass",
                        val taskQueue: String = "strategy-regular-buy", val schedules: Boolean = true)
}

@Configuration
@EnableScheduling
@EnableConfigurationProperties(StrategyProperties::class)
class StrategyConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun strategySettings(p: StrategyProperties) = StrategySettings(p.quoteMaxAge, p.maxSignalsPerStrategyMinute, p.maxSignalsPerUserMinute,
        p.maxPerUser, p.barSize, p.resendWithin, p.regularBuy.requireSession, p.leaseSeconds, p.signalKeep, p.priceCondition.requireSession)

    /** Orders leave the quote listener on virtual threads (01 3.6), so a slow trade answer never holds quotes up. */
    @Bean(destroyMethod = "close")
    fun strategyExecutor(): ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    @Bean
    fun tradeOrders(clients: InternalClients): TradeOrders = TradeOrderClient(clients.forTarget("trade-server"))

    @Bean
    fun virtualAccounts(clients: InternalClients): VirtualAccounts = VirtualAccountClient(clients.forTarget("broker-virtual-server"))

    @Bean
    fun marketLease(clients: InternalClients): MarketLease = MarketLeaseClient(clients.forTarget("market-server"))

    @Bean
    fun marketSessions(clients: InternalClients, clock: Clock): MarketSessions = InstrumentSessions(clients.forTarget("instrument-server"), clock)

    @Bean
    fun stepUpCheck(clients: InternalClients): StepUpCheck = AuthStepUpClient(clients.forTarget("auth-server"))

    @Bean
    fun backtestSettings(p: StrategyProperties): com.pass.strategy.application.BacktestSettings {
        require(p.backtest.keepPerUser >= p.backtest.maxPerUserDay) { "pass.strategy.backtest.keep-per-user must be >= max-per-user-day" }
        return com.pass.strategy.application.BacktestSettings(p.backtest.maxRunning, p.backtest.maxOpenPerUser, p.backtest.maxPerUserDay,
            p.backtest.keepPerUser)
    }

    /** 07 A15: past bars from market (its own target: a year of KIS bars takes seconds), terms from broker-virtual, type from instrument. */
    @Bean
    fun historicalBars(clients: InternalClients): com.pass.strategy.application.port.HistoricalBars =
        com.pass.strategy.infrastructure.clients.MarketBarsClient(clients.forTarget("market-bars"))

    @Bean
    fun accountTerms(clients: InternalClients): com.pass.strategy.application.port.AccountTerms =
        com.pass.strategy.infrastructure.clients.VirtualTermsClient(clients.forTarget("broker-virtual-server"))

    @Bean
    fun instrumentTypes(clients: InternalClients): com.pass.strategy.application.port.InstrumentTypes =
        com.pass.strategy.infrastructure.clients.InstrumentTypeClient(clients.forTarget("instrument-server"))

    @Bean
    fun marketQuoteListener(reader: EventReader, evaluator: QuoteEvaluator, kafka: KafkaTemplate<String, String>) =
        MarketQuoteListener(reader, evaluator, DeadLetters(kafka, MarketQuoteListener.GROUP))

    @Bean
    fun killSwitchBootstrap(consumers: ConsumerFactory<String, String>, reader: EventReader, state: KillSwitchState, log: StrategyLog) =
        KillSwitchBootstrap(consumers, reader, state, log)

    /** Record listeners: retry 1s, 2s, 4s, then `<topic>.dlq` without exception text (01 7.4). Unreadable = DLQ at once. */
    @Bean
    fun kafkaErrorHandler(kafka: KafkaTemplate<String, String>): DefaultErrorHandler {
        val recoverer = DeadLetterPublishingRecoverer(kafka) { record, _ -> TopicPartition("${record.topic()}.dlq", -1) }
        recoverer.excludeHeader(DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_MSG,
            DeadLetterPublishingRecoverer.HeaderNames.HeadersToAdd.EX_STACKTRACE)
        val backOff = ExponentialBackOff(1_000, 2.0).apply { maxAttempts = 3 }
        return DefaultErrorHandler(recoverer, backOff).apply { addNotRetryableExceptions(UnreadableEvent::class.java) }
    }
}
