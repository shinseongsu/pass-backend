package com.pass.market.infrastructure

import com.pass.market.application.MarketLog
import com.pass.market.application.OrderBookService
import com.pass.market.application.QuoteService
import com.pass.market.application.port.OrderBookFeed
import com.pass.market.application.port.QuoteFeed
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SourceSetting
import java.time.Clock
import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import com.pass.market.application.CryptoPairService
import com.pass.market.infrastructure.instrument.InstrumentCryptoPairs
import com.pass.support.internalapi.InternalClients

/** `pass.market` in application.yaml (04-시세.md 2-1). */
@ConfigurationProperties("pass.market")
data class MarketProperties(
    val reuseFor: Duration = Duration.ofSeconds(3),
    /** A REST order book answer is reused this long (06 6-14: Upbit allows 10 order book calls per second per IP). */
    val orderBookReuseFor: Duration = Duration.ofSeconds(1),
    val sources: Map<String, Source> = emptyMap(),
) {
    data class Source(
        val priority: Int = 100,
        val enabled: Boolean = false,
        val shareWithOtherUsers: Boolean = false,
        val ownerUserIds: List<String> = emptyList(),
        val attribution: String = "",
        val compare: Boolean = false,
        /** `DOMESTIC`, `OVERSEAS`, `CRYPTO` (04 2-1). Unset: the stock markets, as before crypto existed. */
        val markets: List<String> = listOf("DOMESTIC", "OVERSEAS"),
    )
}

@Configuration
class MarketConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun marketLog() = MarketLog()

    @Bean
    fun sourceSettings(properties: MarketProperties): SourceSettings {
        val settings = properties.sources.map { (id, s) ->
            val markets = s.markets.map { requireNotNull(QuoteMarket.of(it)) { "pass.market.sources.$id.markets: unknown market $it" } }.toSet()
            SourceSetting(id, s.priority, s.enabled, s.shareWithOtherUsers, s.ownerUserIds.toSet(), s.attribution.ifBlank { id }, s.compare, markets)
        }
        return SourceSettings { settings }
    }

    /** 19-d: coin names and the coin check from instrument (C-13: shown only to users who may see Upbit). */
    @Bean
    fun cryptoPairService(clients: InternalClients, settings: SourceSettings, clock: Clock) =
        CryptoPairService(InstrumentCryptoPairs(clients.forTarget("instrument-server"), clock), settings)

    @Bean
    fun quoteService(feeds: List<QuoteFeed>, store: QuoteStore, settings: SourceSettings, properties: MarketProperties, clock: Clock, log: MarketLog,
                     pairs: CryptoPairService) =
        QuoteService(feeds, store, settings, properties.reuseFor, clock, log, pairs::known)

    /** 04 6.3 과거 봉 (18단계): sources allowed for the user's own calculations. */
    @Bean
    fun barService(feeds: List<com.pass.market.application.BarFeed>, settings: SourceSettings, log: MarketLog) =
        com.pass.market.application.BarService(feeds, settings, log)

    @Bean
    fun orderBookService(feeds: List<OrderBookFeed>, settings: SourceSettings, properties: MarketProperties, clock: Clock, log: MarketLog) =
        OrderBookService(feeds, settings, properties.orderBookReuseFor, clock, log)
}
