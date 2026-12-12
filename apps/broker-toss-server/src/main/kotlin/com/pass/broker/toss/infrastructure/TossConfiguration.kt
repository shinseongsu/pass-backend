package com.pass.broker.toss.infrastructure

import com.pass.broker.toss.application.TossLastPrice
import com.pass.broker.toss.application.TossPrices
import com.pass.broker.toss.application.TossQuoteFailure
import com.pass.client.toss.RestClientTossTransport
import com.pass.client.toss.TossClient
import com.pass.client.toss.TossCredentials
import com.pass.client.toss.TossErrorKind
import com.pass.client.toss.TossFailure
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.support.logging.field
import java.time.Clock
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import tools.jackson.databind.json.JsonMapper

@Configuration
class TossConfiguration {
    private val log = LoggerFactory.getLogger("broker.toss")

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun tossClient(mapper: JsonMapper, settings: Environment, @Value("\${pass.broker.toss.base-url:}") override: String, clock: Clock): TossClient {
        val base = override.trim().ifEmpty { RestClientTossTransport.BASE_URL }
        if (base != RestClientTossTransport.BASE_URL) {
            check(settings.activeProfiles.any { it == "local" || it == "test" }) { "PASS_BROKER_TOSS_BASE_URL is allowed only with the local or test profile" }
            log.atWarn().field("event", "toss.base-url.overridden").field("target", base).log("toss.base-url.overridden")
        }
        return TossClient(RestClientTossTransport(mapper, base), {
            val id = settings.getProperty("pass.broker.toss.client-id").orEmpty().trim()
            val secret = settings.getProperty("pass.broker.toss.client-secret").orEmpty().trim()
            if (id.isEmpty() || secret.isEmpty()) throw TossFailure(TossErrorKind.CONFIGURATION_REQUIRED)
            TossCredentials(id, secret)
        }, clock)
    }

    /** After a 429 no call goes out until `Retry-After` has passed (06 6-13 호출 한도; overview "429 대응"). */
    @Bean
    fun tossPrices(client: TossClient, clock: Clock): TossPrices = object : TossPrices {
        @Volatile private var pausedUntil: Instant = Instant.EPOCH

        override fun prices(symbols: List<String>): List<TossLastPrice> {
            if (clock.instant().isBefore(pausedUntil)) throw TossQuoteFailure(BrokerErrorCode.RATE_LIMITED)
            return try {
                client.prices(symbols).map { TossLastPrice(it.symbol, it.lastPrice, it.currency, it.timestamp) }
            } catch (failure: TossFailure) {
                if (failure.kind == TossErrorKind.RATE_LIMITED) pausedUntil = clock.instant().plusSeconds(failure.retryAfterSeconds ?: 1)
                log.atWarn().field("event", "broker.quote.failed").field("result", "failed").field("broker", "TOSS")
                    .field("errorClass", failure.kind.name).field("brokerCode", failure.code).log("broker.quote.failed")
                throw TossQuoteFailure(BrokerErrorCode.valueOf(failure.kind.name), failure.retryAfterSeconds)
            }
        }
    }
}
