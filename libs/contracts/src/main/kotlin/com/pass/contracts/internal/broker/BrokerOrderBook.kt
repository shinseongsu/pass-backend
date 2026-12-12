package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonIgnore
import com.pass.core.Broker
import java.math.BigDecimal
import java.time.Instant

/**
 * GET /internal/v1/broker/orderbooks/{market}/{symbol} (06 6-6). Crypto exchanges only for now (06 6-14): KIS has no
 * order book REST in this project. Levels go from the best price outwards; prices and quantities are JSON strings
 * because coin quantities carry up to 8 decimals. `bookedAt` is the exchange's own order book time.
 */
data class BrokerOrderBook(
    val environment: String,
    val broker: Broker,
    val market: String,
    val symbol: String,
    val asks: List<BrokerPriceLevel>,
    val bids: List<BrokerPriceLevel>,
    val bookedAt: Instant,
    val fetchedAt: Instant,
)

/**
 * Plain decimal text, never exponent notation: Jackson writes a `BigDecimal` such as 0.00000001 as `1E-8` even with
 * `Shape.STRING`, and order book sizes that small are normal for coins. Build it with [of]; read it with [priceValue].
 */
data class BrokerPriceLevel(val price: String, val quantity: String) {
    @get:JsonIgnore val priceValue: BigDecimal get() = BigDecimal(price)

    @get:JsonIgnore val quantityValue: BigDecimal get() = BigDecimal(quantity)

    companion object {
        fun of(price: BigDecimal, quantity: BigDecimal) = BrokerPriceLevel(price.toPlainString(), quantity.toPlainString())
    }
}

/**
 * The pass shape of a crypto pair (04 6.1, 06 6-14). `market` is [MARKET]; the symbol is the exchange pair code
 * `KRW-BTC` (quote currency first). Only KRW pairs for now: `Currency` has no BTC or USDT, and 19-d decides the rest.
 * Both crypto broker servers and market-server check symbols with [PAIR], so a malformed code never leaves pass.
 */
object CryptoQuotes {
    const val MARKET = "CRYPTO"
    val PAIR = Regex("KRW-[A-Z0-9]{1,15}")

    /** Levels kept per side: both exchanges give at least 15 (Upbit `count`, Bithumb 15 for several pairs, 30 for one). */
    const val ORDER_BOOK_LEVELS = 15
}
