package com.pass.broker.bithumb.application

import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerOrderBook
import com.pass.contracts.internal.broker.BrokerPriceLevel
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.support.logging.field
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** Bithumb's current price of one pair. `prevClose` and `volume` count from **KST 0시** (Upbit: UTC 0시), so they are not mixed. */
data class CoinTicker(val symbol: String, val price: BigDecimal, val prevClose: BigDecimal, val open: BigDecimal, val high: BigDecimal,
                      val low: BigDecimal, val volume: BigDecimal)

/** Best prices outwards; `first` is the price, `second` the size. */
data class CoinOrderBook(val symbol: String, val asks: List<Pair<BigDecimal, BigDecimal>>, val bids: List<Pair<BigDecimal, BigDecimal>>, val bookedAt: Instant)

/** Bithumb 현재가-조회 and 호가-조회 behind a port, so the application never sees Bithumb JSON. */
interface BithumbMarketData {
    fun ticker(symbol: String): CoinTicker

    /** Bithumb has no level count: one pair gives up to 30 levels, cut here to the pass size. */
    fun orderBook(symbol: String): CoinOrderBook
}

class BithumbQuoteFailure(val code: BrokerErrorCode) : RuntimeException(code.name, null, false, false)

/**
 * Coin quotes for market-server in the shared contracts shape (06 6-6, 6-14): `market=CRYPTO`, symbol `KRW-BTC`,
 * `environment=bithumb-public` (a public read connection, not an investment environment), `broker=BITHUMB`. Read-only.
 */
@Service
class BithumbQuoteService(private val data: BithumbMarketData, private val clock: Clock) {
    private val log = LoggerFactory.getLogger("broker.bithumb")

    fun quote(market: String, symbol: String): BrokerQuote {
        val code = checked(market, symbol)
        val t = data.ticker(code)
        log.atDebug().field("event", "broker.quote.complete").field("result", "success").field("broker", "BITHUMB").field("symbol", code).log("broker.quote.complete")
        return BrokerQuote(ENVIRONMENT, Broker.BITHUMB, CryptoQuotes.MARKET, null, code, Currency.KRW, t.price, t.prevClose, t.open, t.high, t.low,
            t.volume, clock.instant())
    }

    fun orderBook(market: String, symbol: String): BrokerOrderBook {
        val code = checked(market, symbol)
        val book = data.orderBook(code)
        log.atDebug().field("event", "broker.orderbook.complete").field("result", "success").field("broker", "BITHUMB").field("symbol", code)
            .log("broker.orderbook.complete")
        fun levels(rows: List<Pair<BigDecimal, BigDecimal>>) = rows.take(CryptoQuotes.ORDER_BOOK_LEVELS).map { BrokerPriceLevel.of(it.first, it.second) }
        return BrokerOrderBook(ENVIRONMENT, Broker.BITHUMB, CryptoQuotes.MARKET, code, levels(book.asks), levels(book.bids), book.bookedAt, clock.instant())
    }

    private fun checked(market: String, symbol: String): String {
        val code = symbol.trim().uppercase()
        if (market != CryptoQuotes.MARKET || !code.matches(CryptoQuotes.PAIR)) throw BithumbQuoteFailure(BrokerErrorCode.INVALID_SYMBOL)
        return code
    }

    private companion object {
        const val ENVIRONMENT = "bithumb-public"
    }
}
