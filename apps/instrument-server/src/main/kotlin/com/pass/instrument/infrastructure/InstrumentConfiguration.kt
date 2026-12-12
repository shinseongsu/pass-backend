package com.pass.instrument.infrastructure

import com.pass.instrument.application.CalendarSettings
import com.pass.instrument.application.port.SearchSetup
import com.pass.instrument.domain.CalendarMarket
import com.pass.instrument.infrastructure.search.ElasticsearchIndex
import com.pass.support.logging.field
import java.time.Clock
import java.time.Duration
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling
import com.pass.instrument.application.port.CryptoPairSource
import com.pass.instrument.infrastructure.broker.UpbitPairSource
import com.pass.support.internalapi.InternalClients

/** `pass.instrument.closing-auction.<시장>`: 마감 동시호가 length before the regular close (결정 A8, 03 4.2). */
@ConfigurationProperties("pass.instrument")
data class CalendarProperties(val closingAuction: Map<CalendarMarket, Duration> = emptyMap())

@Configuration
@EnableScheduling
class InstrumentConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun calendarSettings(properties: CalendarProperties) = CalendarSettings(properties.closingAuction)

    /** 19-d: Upbit's KRW pair list through broker-upbit-server (the only server that talks to Upbit). */
    @Bean
    fun cryptoPairSource(clients: InternalClients): CryptoPairSource = UpbitPairSource(clients.forTarget("broker-upbit-server"))

    /** Elasticsearch down at start is not fatal: search falls back to MySQL until the index is reachable again. */
    @Bean
    fun searchSetup(index: ElasticsearchIndex) = SearchSetup {
        runCatching { index.ensureIndex() }.onFailure {
            LoggerFactory.getLogger("instrument.search").atWarn().field("event", "instrument.search.unavailable").field("result", "fallback")
                .field("errorClass", it.javaClass.simpleName).log("instrument.search.unavailable")
        }
    }
}
