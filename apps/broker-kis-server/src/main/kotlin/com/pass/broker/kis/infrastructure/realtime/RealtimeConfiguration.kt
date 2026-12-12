package com.pass.broker.kis.infrastructure.realtime

import com.pass.broker.kis.application.BrokerEvents
import com.pass.broker.kis.application.BrokerGateway
import com.pass.broker.kis.application.OverseasQuotePoller
import com.pass.broker.kis.application.RealtimeConnection
import com.pass.broker.kis.application.RealtimeHealth
import com.pass.broker.kis.application.RealtimeLog
import com.pass.broker.kis.application.RealtimeSubscriptionService
import com.pass.broker.kis.infrastructure.events.KafkaBrokerEvents
import com.pass.client.kis.KisApprovalKeyProvider
import com.pass.client.kis.KisCredentialResolver
import com.pass.client.kis.KisLog
import com.pass.client.kis.KisRealtimeSession
import com.pass.client.kis.KisTransport
import com.pass.client.kis.KisWebSocketUrls
import com.pass.core.InvestEnvironment
import com.pass.support.kafka.EventPublisher
import com.pass.support.logging.field
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import tools.jackson.databind.json.JsonMapper

/** Realtime quotes (06 6-7, 6-10-4~6, 7-1, 7-4). The socket opens on the first subscription, not at start-up. */
@Configuration
@EnableScheduling
class RealtimeConfiguration {
    private val log = LoggerFactory.getLogger(RealtimeConfiguration::class.java)

    /** A non-official WebSocket address (the fake broker) only with the local or test profile, as for REST (12-1). */
    @Bean
    fun kisWebSocketUrls(@Value("\${pass.broker.kis.paper-ws-url:}") override: String, settings: Environment): KisWebSocketUrls {
        val urls = KisWebSocketUrls(override)
        if (urls.overridden) {
            check(settings.activeProfiles.any { it == "local" || it == "test" }) { "PASS_BROKER_KIS_PAPER_WS_URL is allowed only with the local or test profile" }
            log.atWarn().field("event", "kis.ws-url.overridden").field("target", urls.paper).log("kis.ws-url.overridden")
        }
        return urls
    }

    @Bean
    fun kisApprovalKeyProvider(transport: KisTransport, log: KisLog) = KisApprovalKeyProvider(transport, log)

    @Bean(destroyMethod = "close")
    fun kisRealtimeAdapter(urls: KisWebSocketUrls, keys: KisApprovalKeyProvider, credentials: KisCredentialResolver, mapper: JsonMapper,
                           log: KisLog, clock: Clock): KisRealtimeAdapter = KisRealtimeAdapter({ listener ->
        KisRealtimeSession(InvestEnvironment.KR_DEMO, { credentials.resolve(InvestEnvironment.KR_DEMO) }, keys, urls, mapper, log, listener, clock)
    }, if (urls.overridden) "FAKE" else "KIS", log, clock)

    @Bean
    fun brokerEvents(publisher: EventPublisher): BrokerEvents = KafkaBrokerEvents(publisher)

    @Bean
    fun realtimeLog() = RealtimeLog()

    @Bean
    fun realtimeHealth(events: BrokerEvents, connection: RealtimeConnection, clock: Clock) = RealtimeHealth(events, { connection.upstream }, clock)

    /**
     * Registrations per WebSocket session. Not in the KIS spec workbook; KIS's official sample refuses more than 40
     * (open-trading-api `kis_auth.py` "Subscription's max is 40", checked 2026-12-09). 확인 필요 on the KIS portal.
     */
    @Bean
    fun realtimeSubscriptionService(connection: RealtimeConnection, events: BrokerEvents, health: RealtimeHealth, log: RealtimeLog,
                                    @Value("\${pass.broker.kis.realtime.max-registrations:40}") limit: Int) =
        RealtimeSubscriptionService(connection, events, health, log, limit)

    @Bean
    fun overseasQuotePoller(subscriptions: RealtimeSubscriptionService, gateway: BrokerGateway, events: BrokerEvents, log: RealtimeLog) =
        OverseasQuotePoller(subscriptions, gateway, events, log)

    @Bean
    fun realtimeSchedule(poller: OverseasQuotePoller, health: RealtimeHealth) = RealtimeSchedule(poller, health)

    class RealtimeSchedule(private val poller: OverseasQuotePoller, private val health: RealtimeHealth) {
        @Scheduled(fixedDelayString = "\${pass.broker.kis.realtime.poll-interval:2s}", initialDelayString = "5s")
        fun poll() = poller.poll()

        @Scheduled(fixedRateString = "60s", initialDelayString = "60s")
        fun heartbeat() = health.publish()
    }
}
