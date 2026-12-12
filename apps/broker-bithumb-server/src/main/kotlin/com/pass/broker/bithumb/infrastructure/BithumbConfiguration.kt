package com.pass.broker.bithumb.infrastructure

import com.pass.broker.bithumb.application.CoinOrderBook
import com.pass.broker.bithumb.application.CoinTicker
import com.pass.broker.bithumb.application.BithumbMarketData
import com.pass.broker.bithumb.application.BithumbQuoteFailure
import com.pass.client.bithumb.RestClientBithumbTransport
import com.pass.client.bithumb.BithumbClient
import com.pass.client.bithumb.BithumbErrorKind
import com.pass.client.bithumb.BithumbFailure
import com.pass.client.bithumb.BithumbRateGuard
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.support.logging.field
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper

@Configuration
class BithumbConfiguration {
    private val log = LoggerFactory.getLogger("broker.bithumb")

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun bithumbClient(mapper: JsonMapper, clock: Clock): BithumbClient = BithumbClient(RestClientBithumbTransport(mapper), BithumbRateGuard(clock))

    /** Bithumb failures become broker error codes; 429 answers RATE_LIMITED so market asks the next source. */
    @Bean
    fun bithumbMarketData(client: BithumbClient): BithumbMarketData = object : BithumbMarketData {
        override fun ticker(symbol: String) = call("quote", symbol) {
            client.ticker(symbol).let { CoinTicker(symbol, it.tradePrice, it.prevClosingPrice, it.openingPrice, it.highPrice, it.lowPrice, it.accTradeVolume) }
        }

        override fun orderBook(symbol: String) = call("orderbook", symbol) {
            client.orderbook(symbol).let { book ->
                CoinOrderBook(symbol, book.units.map { it.askPrice to it.askSize }, book.units.map { it.bidPrice to it.bidSize }, book.timestamp)
            }
        }

        private fun <T> call(what: String, symbol: String, block: () -> T): T = try {
            block()
        } catch (failure: BithumbFailure) {
            log.atWarn().field("event", "broker.$what.failed").field("result", "failed").field("broker", "BITHUMB").field("symbol", symbol)
                .field("errorClass", failure.kind.name).field("status", failure.status).field("retryAfterSeconds", failure.retryAfterSeconds)
                .log("broker.$what.failed")
            throw BithumbQuoteFailure(when (failure.kind) {
                BithumbErrorKind.RATE_LIMITED -> BrokerErrorCode.RATE_LIMITED
                BithumbErrorKind.UPSTREAM_UNREACHABLE -> BrokerErrorCode.UPSTREAM_UNREACHABLE
                BithumbErrorKind.UPSTREAM_HTTP_ERROR -> BrokerErrorCode.UPSTREAM_HTTP_ERROR
                BithumbErrorKind.INVALID_RESPONSE -> BrokerErrorCode.INVALID_RESPONSE
                BithumbErrorKind.INVALID_SYMBOL -> BrokerErrorCode.INVALID_SYMBOL
            })
        }
    }
}
