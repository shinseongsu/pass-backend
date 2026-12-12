package com.pass.market.domain

import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.core.Market
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * Markets market-server serves quotes for (04 6.1). [core] is the shared `Market` of orders and accounts (19-d: coins
 * too, `Market.CRYPTO`).
 */
enum class QuoteMarket(val core: Market) {
    DOMESTIC(Market.DOMESTIC), OVERSEAS(Market.OVERSEAS), CRYPTO(Market.CRYPTO);

    companion object {
        val STOCKS = setOf(DOMESTIC, OVERSEAS)

        fun of(name: String): QuoteMarket? = entries.firstOrNull { it.name == name.trim().uppercase() }
    }
}

/**
 * Which instrument a quote is for (04-시세.md 6.1). Domestic: 6-character code (ETN with a leading Q).
 * Overseas: exchange + ticker. Exchange codes are the 3-letter ones of 04 6.1 (NAS, NYS, AMS); the 4-letter codes
 * instrument-server stores (NASD, NYSE, AMEX) are accepted and turned into them. Crypto: the exchange pair code
 * (`CRYPTO:KRW-BTC`, contracts `CryptoQuotes`), the same at Upbit and Bithumb, so one key serves both sources.
 */
data class SymbolKey(val market: QuoteMarket, val exchange: String?, val symbol: String) {
    /** `DOMESTIC:005930`, `OVERSEAS:NAS.AAPL`: the key used in Redis and in the screen. */
    val id: String get() = if (exchange == null) "$market:$symbol" else "$market:$exchange.$symbol"

    companion object {
        private val domestic = Regex("Q?[0-9A-Z]{6}")
        private val ticker = Regex("[A-Z0-9][A-Z0-9.\\-]{0,15}")
        private val exchanges = mapOf("NAS" to "NAS", "NASD" to "NAS", "NYS" to "NYS", "NYSE" to "NYS", "AMS" to "AMS", "AMEX" to "AMS")

        /** `market` + `symbol` as in the URL: `DOMESTIC` + `005930`, `OVERSEAS` + `NAS.AAPL`, `CRYPTO` + `KRW-BTC`. Null when malformed. */
        fun of(market: String, symbol: String): SymbolKey? {
            val type = QuoteMarket.of(market) ?: return null
            val text = symbol.trim().uppercase()
            if (type == QuoteMarket.DOMESTIC) return if (domestic.matches(text)) SymbolKey(type, null, text) else null
            if (type == QuoteMarket.CRYPTO) return if (CryptoQuotes.PAIR.matches(text)) SymbolKey(type, null, text) else null
            val exchange = exchanges[text.substringBefore('.', "")] ?: return null
            val code = text.substringAfter('.')
            return if (ticker.matches(code)) SymbolKey(type, exchange, code) else null
        }

        /** `DOMESTIC:005930` form, used by the multi-quote query. */
        fun parse(id: String): SymbolKey? = id.split(':', limit = 2).takeIf { it.size == 2 }?.let { of(it[0], it[1]) }
    }
}

/** One current price with where it came from. Prices are exact decimals; the screen shows them as text. */
data class Quote(
    val key: SymbolKey,
    val currency: String,
    val price: BigDecimal,
    val prevClose: BigDecimal?,
    val open: BigDecimal?,
    val high: BigDecimal?,
    val low: BigDecimal?,
    val volume: BigDecimal?,
    /** Source setting name (`KIS`, `TOSS`, `UPBIT`) and how it was read (`KIS_REST`). */
    val sourceId: String,
    val source: String,
    /** When market received it (`receivedAt`). */
    val fetchedAt: Instant,
    /** Exchange trade time; null for REST answers, which carry none (06 6-6). */
    val tradedAt: Instant? = null,
    /** Investment environment of the broker connection (`kr-demo`, `us-demo`). */
    val environment: String? = null,
    /** When the broker received it (`broker.quote` envelope `occurredAt`). */
    val eventAt: Instant? = null,
    /** Freshness kept in Redis (`LIVE`, `STALE`, `CLOSED`, 04 5.1); null for a value read just now (live by definition). */
    val state: String? = null,
) {
    val change: BigDecimal? get() = prevClose?.let { price - it }
    val changeRate: BigDecimal? get() = prevClose?.takeIf { it.signum() > 0 }?.let {
        (price - it).multiply(BigDecimal(100)).divide(it, 2, RoundingMode.HALF_UP)
    }
}

/** Realtime channels a holder can ask for (04 6.2 `channels`). */
enum class Channel { QUOTE, ORDERBOOK }

data class PriceStep(val price: BigDecimal, val quantity: BigDecimal)

/** Latest order book of one symbol (04 5장 `market:orderbook:*`). */
data class OrderBook(val key: SymbolKey, val asks: List<PriceStep>, val bids: List<PriceStep>, val bookedAt: Instant, val source: String, val sourceId: String)
