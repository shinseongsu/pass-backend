package com.pass.broker.kis.infrastructure.kis

import com.pass.support.logging.field
import com.pass.client.kis.KisBalanceClient
import com.pass.client.kis.KisBaseUrls
import com.pass.client.kis.KisCredentialResolver
import com.pass.client.kis.KisLog
import com.pass.client.kis.KisQuoteClient
import com.pass.client.kis.KisBarClient
import com.pass.client.kis.KisRequestScheduler
import com.pass.client.kis.KisTokenProvider
import com.pass.client.kis.KisTransport
import com.pass.client.kis.RestClientKisTransport
import java.time.Clock
import java.time.Duration
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import tools.jackson.databind.json.JsonMapper

@Configuration
class KisClientConfiguration {
    private val log = LoggerFactory.getLogger(KisClientConfiguration::class.java)

    /** A non-official paper address (the fake broker) is accepted only with the local or test profile (06-증권사-연결.md 12-1). */
    @Bean
    fun kisBaseUrls(@Value("\${pass.broker.kis.paper-base-url:}") override: String, settings: Environment): KisBaseUrls {
        val urls = KisBaseUrls(override)
        if (urls.overridden) {
            check(settings.activeProfiles.any { it == "local" || it == "test" }) {
                "PASS_BROKER_KIS_PAPER_BASE_URL is allowed only with the local or test profile"
            }
            log.atWarn().field("event", "kis.base-url.overridden").field("target", urls.paper).log("kis.base-url.overridden")
        }
        return urls
    }

    @Bean
    fun kisCredentialResolver(settings: Environment) = KisCredentialResolver(settings::getProperty)

    @Bean
    fun kisLog() = KisLog()

    @Bean
    fun kisTransport(mapper: JsonMapper, urls: KisBaseUrls, @Value("\${pass.broker.kis.paper-request-interval:1s}") interval: Duration): KisTransport =
        RestClientKisTransport(mapper, urls, KisRequestScheduler(interval.toNanos()))

    @Bean
    fun kisTokenProvider(transport: KisTransport, urls: KisBaseUrls, log: KisLog) = KisTokenProvider(transport, urls, log)

    @Bean
    fun kisBalanceClient(transport: KisTransport, tokens: KisTokenProvider, log: KisLog) = KisBalanceClient(transport, tokens, log)

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun kisQuoteClient(transport: KisTransport, tokens: KisTokenProvider, log: KisLog) = KisQuoteClient(transport, tokens, log)

    @Bean
    fun kisBarClient(transport: KisTransport, tokens: KisTokenProvider, log: KisLog) = KisBarClient(transport, tokens, log)
}
