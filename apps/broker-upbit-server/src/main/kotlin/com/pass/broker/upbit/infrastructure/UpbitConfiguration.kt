package com.pass.broker.upbit.infrastructure

import com.pass.broker.upbit.application.CoinOrderBook
import com.pass.broker.upbit.application.CoinPair
import com.pass.broker.upbit.application.CoinTicker
import com.pass.broker.upbit.application.UpbitMarketData
import com.pass.broker.upbit.application.UpbitQuoteFailure
import com.pass.client.upbit.RestClientUpbitTransport
import com.pass.client.upbit.UpbitClient
import com.pass.client.upbit.UpbitErrorKind
import com.pass.client.upbit.UpbitFailure
import com.pass.client.upbit.UpbitRateGuard
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.support.logging.field
import java.time.Clock
import org.slf4j.LoggerFactory
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import tools.jackson.databind.json.JsonMapper

@Configuration
class UpbitConfiguration {
    private val log = LoggerFactory.getLogger("broker.upbit")

    @Bean
    fun clock(): Clock = Clock.systemUTC()

    @Bean
    fun upbitClient(mapper: JsonMapper, clock: Clock): UpbitClient = UpbitClient(RestClientUpbitTransport(mapper), UpbitRateGuard(clock))

    /** Upbit failures become broker error codes; 418 and 429 both answer RATE_LIMITED so market asks the next source. */
    @Bean
    fun upbitMarketData(client: UpbitClient): UpbitMarketData = object : UpbitMarketData {
        override fun ticker(symbol: String) = call("quote", symbol) {
            client.ticker(symbol).let { CoinTicker(symbol, it.tradePrice, it.prevClosingPrice, it.openingPrice, it.highPrice, it.lowPrice, it.accTradeVolume) }
        }

        override fun orderBook(symbol: String, levels: Int) = call("orderbook", symbol) {
            client.orderbook(symbol, levels).let { book ->
                CoinOrderBook(symbol, book.units.map { it.askPrice to it.askSize }, book.units.map { it.bidPrice to it.bidSize }, book.timestamp)
            }
        }

        override fun krwPairs() = call("markets", "KRW") {
            client.krwPairs().map { CoinPair(it.market, it.koreanName, it.englishName, it.warning, it.cautions) }
        }

        private fun <T> call(what: String, symbol: String, block: () -> T): T = try {
            block()
        } catch (failure: UpbitFailure) {
            log.atWarn().field("event", "broker.$what.failed").field("result", "failed").field("broker", "UPBIT").field("symbol", symbol)
                .field("errorClass", failure.kind.name).field("status", failure.status).field("retryAfterSeconds", failure.retryAfterSeconds)
                .log("broker.$what.failed")
            throw UpbitQuoteFailure(when (failure.kind) {
                UpbitErrorKind.RATE_LIMITED, UpbitErrorKind.BLOCKED -> BrokerErrorCode.RATE_LIMITED
                UpbitErrorKind.UPSTREAM_UNREACHABLE -> BrokerErrorCode.UPSTREAM_UNREACHABLE
                UpbitErrorKind.UPSTREAM_HTTP_ERROR -> BrokerErrorCode.UPSTREAM_HTTP_ERROR
                UpbitErrorKind.INVALID_RESPONSE -> BrokerErrorCode.INVALID_RESPONSE
                UpbitErrorKind.INVALID_SYMBOL -> BrokerErrorCode.INVALID_SYMBOL
            })
        }
    }
}
