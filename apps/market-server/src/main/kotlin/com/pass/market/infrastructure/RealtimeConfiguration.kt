package com.pass.market.infrastructure

import com.pass.market.application.FreshnessMonitor
import com.pass.market.application.MarketLog
import com.pass.market.application.QuoteIngestService
import com.pass.market.application.QuoteViews
import com.pass.market.application.SourceCrossCheck
import com.pass.market.application.port.QuoteFeed
import io.micrometer.core.instrument.DistributionSummary
import io.micrometer.core.instrument.MeterRegistry
import com.pass.market.application.StreamHub
import com.pass.market.application.SubscriptionManager
import com.pass.market.application.port.MarketHours
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.QuoteWriter
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.FeedHealthBook
import com.pass.market.domain.SubscriptionBook
import com.pass.market.infrastructure.broker.BrokerSubscriptionClient
import com.pass.market.infrastructure.instrument.InstrumentMarketHours
import com.pass.market.infrastructure.kafka.BrokerHealthListener
import com.pass.market.infrastructure.kafka.BrokerQuoteListener
import com.pass.market.infrastructure.kafka.KafkaMarketQuotePublisher
import com.pass.support.internalapi.InternalClients
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventPublisher
import com.pass.support.kafka.EventReader
import java.time.Clock
import java.time.Duration
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled

/** Realtime quotes (04 7장, 6.4, 6.5, 5.1): Kafka in and out, broker subscriptions, SSE hub, freshness. */
@Configuration
@EnableScheduling
class RealtimeConfiguration {
    @Bean
    fun marketHours(clients: InternalClients, clock: Clock): MarketHours = InstrumentMarketHours(clients.forTarget("instrument-server"), clock)

    @Bean
    fun subscriptionManager(clients: InternalClients, hours: MarketHours, clock: Clock, log: MarketLog,
                            @Value("\${pass.market.subscribe-only-in-session:true}") onlyInSession: Boolean) =
        SubscriptionManager(SubscriptionBook(Duration.ofSeconds(30)), BrokerSubscriptionClient(clients.forTarget("broker-kis-server")), hours,
            onlyInSession, Duration.ofSeconds(30), clock, log)

    @Bean
    fun streamHub(subscriptions: SubscriptionManager, store: QuoteStore, settings: SourceSettings, clock: Clock, log: MarketLog) =
        StreamHub(subscriptions, store, settings, { QuoteViews.of(it) }, clock, log)

    @Bean
    fun freshnessMonitor(subscriptions: SubscriptionManager, writer: QuoteWriter, hours: MarketHours, hub: StreamHub, clock: Clock, log: MarketLog) =
        FreshnessMonitor(subscriptions, writer, hours, hub, clock, log)

    @Bean
    fun quoteIngestService(writer: QuoteWriter, settings: SourceSettings, hub: StreamHub, freshness: FreshnessMonitor, publisher: EventPublisher,
                           clock: Clock, log: MarketLog) =
        QuoteIngestService(writer, settings, hub, freshness, KafkaMarketQuotePublisher(publisher), clock, log)

    @Bean
    fun brokerQuoteListener(reader: EventReader, ingest: QuoteIngestService, kafka: KafkaTemplate<String, String>) =
        BrokerQuoteListener(reader, ingest, DeadLetters(kafka, BrokerQuoteListener.GROUP))

    /** 결정 B9: quote feeds' health, 3 minutes without news = UNKNOWN (brokers repeat every minute). */
    @Bean
    fun feedHealthBook() = FeedHealthBook(Duration.ofMinutes(3))

    @Bean
    fun brokerHealthListener(reader: EventReader, book: FeedHealthBook, kafka: KafkaTemplate<String, String>, clock: Clock) =
        BrokerHealthListener(reader, book, DeadLetters(kafka, BrokerHealthListener.GROUP), clock)

    @Bean
    fun sourceCrossCheck(subscriptions: SubscriptionManager, store: QuoteStore, feeds: List<QuoteFeed>, settings: SourceSettings, registry: MeterRegistry,
                         clock: Clock, log: MarketLog) =
        SourceCrossCheck(subscriptions, store, feeds, settings, { market, shown, other, ratio ->
            DistributionSummary.builder("pass_market_source_price_gap_ratio").tags("market", market, "shown", shown, "other", other)
                .register(registry).record(ratio)
        }, clock, log)

    @Bean
    fun realtimeSchedule(hub: StreamHub, subscriptions: SubscriptionManager, freshness: FreshnessMonitor, crossCheck: SourceCrossCheck) =
        RealtimeSchedule(hub, subscriptions, freshness, crossCheck)

    class RealtimeSchedule(private val hub: StreamHub, private val subscriptions: SubscriptionManager, private val freshness: FreshnessMonitor,
                           private val crossCheck: SourceCrossCheck) {
        /** 04 2-1 대조: once a minute, symbols on screen only. */
        @Scheduled(fixedDelay = 60_000, initialDelay = 30_000)
        fun crossCheck() = crossCheck.run()

        /** 04 사용자 결정 3: the latest value per symbol every 250 ms. */
        @Scheduled(fixedRate = 250)
        fun flush() = hub.flush()

        @Scheduled(fixedRate = 15_000, initialDelay = 15_000)
        fun ping() = hub.ping()

        @Scheduled(fixedDelay = 5_000, initialDelay = 5_000)
        fun reconcile() = subscriptions.tick()

        /** 04 5.1: every 2 seconds. */
        @Scheduled(fixedDelay = 2_000, initialDelay = 2_000)
        fun freshness() = freshness.check()
    }
}
