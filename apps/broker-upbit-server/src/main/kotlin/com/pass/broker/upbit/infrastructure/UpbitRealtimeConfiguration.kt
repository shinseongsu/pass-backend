package com.pass.broker.upbit.infrastructure

import com.pass.broker.upbit.application.CoinTick
import com.pass.broker.upbit.application.QuotePublisher
import com.pass.broker.upbit.application.TickerFeed
import com.pass.broker.upbit.application.UpbitMarketData
import com.pass.broker.upbit.application.UpbitRealtimeService
import com.pass.client.upbit.UpbitTickerStream
import com.pass.contracts.event.QuoteEventTypes
import com.pass.contracts.event.QuoteTopics
import com.pass.support.kafka.EventPublisher
import java.time.Clock
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import tools.jackson.databind.json.JsonMapper

/**
 * 19-d realtime (06 6-14): Upbit WebSocket ticker → `broker.quote` (market `CRYPTO`, environment `upbit-public`).
 * `pass.broker-upbit.realtime.enabled=false` keeps the socket closed (tests, or a network that blocks Upbit).
 */
@Configuration
@EnableScheduling
@ConditionalOnProperty("pass.broker-upbit.realtime.enabled", havingValue = "true", matchIfMissing = true)
class UpbitRealtimeConfiguration {
    @Bean(destroyMethod = "close")
    fun upbitTickerStream(mapper: JsonMapper, service: org.springframework.beans.factory.ObjectProvider<UpbitRealtimeService>) =
        UpbitTickerStream(mapper, { frame ->
            service.getObject().onTick(CoinTick(frame.code, frame.tradePrice, frame.signedChangePrice, frame.signedChangeRate, frame.openingPrice,
                frame.highPrice, frame.lowPrice, frame.tradeVolume, frame.accTradeVolume, frame.accTradePrice, frame.tradeTimestamp))
        })

    @Bean
    fun upbitRealtimeService(data: UpbitMarketData, stream: UpbitTickerStream, publisher: EventPublisher, clock: Clock,
                             @Value("\${pass.broker-upbit.realtime.max-codes:400}") maxCodes: Int) =
        UpbitRealtimeService(data, TickerFeed { stream.subscribe(it) }, QuotePublisher { payload ->
            publisher.publish(QuoteTopics.BROKER_QUOTE, publisher.envelope(QuoteEventTypes.BROKER_TRADE,
                QuoteTopics.key(payload.market, payload.symbol), 0, payload, ENVIRONMENT, payload.receivedAt))
        }, maxCodes, clock)

    @Bean
    fun upbitRealtimeSchedule(service: UpbitRealtimeService) = Schedule(service)

    class Schedule(private val service: UpbitRealtimeService) {
        /** The pair list every 10 minutes (a new listing joins, a delisted pair leaves); the first right after start. */
        @Scheduled(fixedDelayString = "\${pass.broker-upbit.realtime.codes-every:10m}", initialDelay = 1_000)
        fun codes() = service.refreshCodes()

        /** Latest value per pair every 500 ms. */
        @Scheduled(fixedRate = 500, initialDelay = 2_000)
        fun flush() = service.flush()
    }

    private companion object {
        /** A public read connection, not an investment environment (06 6-14, the REST answers say the same). */
        const val ENVIRONMENT = "upbit-public"
    }
}
