package com.pass.broker.upbit.application

import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerOrderBook
import com.pass.contracts.internal.broker.BrokerPriceLevel
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.contracts.internal.broker.CryptoMarketItem
import com.pass.contracts.internal.broker.CryptoMarketList
import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.support.logging.field
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** Upbit's current price of one pair. `prevClose`, `open`, `high`, `low` and `volume` count from UTC 0시 (KST 09시). */
data class CoinTicker(val symbol: String, val price: BigDecimal, val prevClose: BigDecimal, val open: BigDecimal, val high: BigDecimal,
                      val low: BigDecimal, val volume: BigDecimal)

/** Best prices outwards; `first` is the price, `second` the size. */
data class CoinOrderBook(val symbol: String, val asks: List<Pair<BigDecimal, BigDecimal>>, val bids: List<Pair<BigDecimal, BigDecimal>>, val bookedAt: Instant)

/** One KRW pair Upbit lists now, with 유의 ([warning]) and the 주의 kinds that are on ([cautions], 19-d C-9). */
data class CoinPair(val symbol: String, val nameKo: String, val nameEn: String?, val warning: Boolean, val cautions: List<String>)

/** Upbit list-tickers, list-orderbooks and list-trading-pairs behind a port, so the application never sees Upbit JSON. */
interface UpbitMarketData {
    fun ticker(symbol: String): CoinTicker

    fun orderBook(symbol: String, levels: Int): CoinOrderBook

    /** KRW pairs only (C-11). */
    fun krwPairs(): List<CoinPair>
}

class UpbitQuoteFailure(val code: BrokerErrorCode) : RuntimeException(code.name, null, false, false)

/**
 * Coin quotes for market-server in the shared contracts shape (06 6-6, 6-14): `market=CRYPTO`, symbol `KRW-BTC`,
 * `environment=upbit-public` (a public read connection, not an investment environment), `broker=UPBIT`. Read-only.
 */
@Service
class UpbitQuoteService(private val data: UpbitMarketData, private val clock: Clock) {
    private val log = LoggerFactory.getLogger("broker.upbit")

    fun quote(market: String, symbol: String): BrokerQuote {
        val code = checked(market, symbol)
        val t = data.ticker(code)
        log.atDebug().field("event", "broker.quote.complete").field("result", "success").field("broker", "UPBIT").field("symbol", code).log("broker.quote.complete")
        return BrokerQuote(ENVIRONMENT, Broker.UPBIT, CryptoQuotes.MARKET, null, code, Currency.KRW, t.price, t.prevClose, t.open, t.high, t.low,
            t.volume, clock.instant())
    }

    fun orderBook(market: String, symbol: String): BrokerOrderBook {
        val code = checked(market, symbol)
        val book = data.orderBook(code, CryptoQuotes.ORDER_BOOK_LEVELS)
        log.atDebug().field("event", "broker.orderbook.complete").field("result", "success").field("broker", "UPBIT").field("symbol", code)
            .log("broker.orderbook.complete")
        fun levels(rows: List<Pair<BigDecimal, BigDecimal>>) = rows.take(CryptoQuotes.ORDER_BOOK_LEVELS).map { BrokerPriceLevel.of(it.first, it.second) }
        return BrokerOrderBook(ENVIRONMENT, Broker.UPBIT, CryptoQuotes.MARKET, code, levels(book.asks), levels(book.bids), book.bookedAt, clock.instant())
    }

    /** `GET /internal/v1/broker/markets/CRYPTO` for instrument-server (19-d, contracts `CryptoMarketList`, KRW pairs only). */
    fun markets(market: String): CryptoMarketList {
        if (market != CryptoQuotes.MARKET) throw UpbitQuoteFailure(BrokerErrorCode.INVALID_SYMBOL)
        val pairs = data.krwPairs()
        log.atInfo().field("event", "broker.markets.complete").field("result", "success").field("broker", "UPBIT").field("count", pairs.size)
            .log("broker.markets.complete")
        return CryptoMarketList(Broker.UPBIT, pairs.map { CryptoMarketItem(it.symbol, it.nameKo, it.nameEn, it.warning, it.cautions) }, clock.instant())
    }

    private fun checked(market: String, symbol: String): String {
        val code = symbol.trim().uppercase()
        if (market != CryptoQuotes.MARKET || !code.matches(CryptoQuotes.PAIR)) throw UpbitQuoteFailure(BrokerErrorCode.INVALID_SYMBOL)
        return code
    }

    private companion object {
        const val ENVIRONMENT = "upbit-public"
    }
}
