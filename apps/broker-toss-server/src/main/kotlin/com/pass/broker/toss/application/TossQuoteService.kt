package com.pass.broker.toss.application

import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.support.logging.field
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** One Toss price (PriceResponse). No base price, open, high, low or volume exist in it. */
data class TossLastPrice(val symbol: String, val price: BigDecimal, val currency: String, val at: Instant?)

/** Toss getPrices behind a port, so the application never sees Toss JSON. */
fun interface TossPrices {
    fun prices(symbols: List<String>): List<TossLastPrice>
}

class TossQuoteFailure(val code: BrokerErrorCode, val retryAfterSeconds: Long? = null) : RuntimeException(code.name, null, false, false)

/**
 * Current price for market-server in the shared `BrokerQuote` shape (06 6-6). Toss symbols carry no exchange, so
 * `OVERSEAS` + `NAS`/`NYS`/`AMS` keeps the exchange from the request. `environment` is `toss-read`: a read-only
 * connection, not an investment environment. Only the price and its time are filled; the rest stays empty.
 */
@Service
class TossQuoteService(private val prices: TossPrices, private val clock: Clock) {
    private val log = LoggerFactory.getLogger("broker.toss")

    fun quote(market: String, symbol: String, exchange: String?): BrokerQuote {
        val code = symbol.trim().uppercase()
        val currency = when {
            market == "DOMESTIC" && code.matches(DOMESTIC) -> Currency.KRW
            market == "OVERSEAS" && code.matches(OVERSEAS) && exchange in EXCHANGES -> Currency.USD
            else -> throw TossQuoteFailure(BrokerErrorCode.INVALID_SYMBOL)
        }
        val found = prices.prices(listOf(code)).firstOrNull { it.symbol.equals(code, ignoreCase = true) }
            ?: throw TossQuoteFailure(BrokerErrorCode.INVALID_SYMBOL)
        if (found.currency != currency.name) throw TossQuoteFailure(BrokerErrorCode.INVALID_RESPONSE)
        log.atDebug().field("event", "broker.quote.complete").field("result", "success").field("broker", "TOSS").field("symbol", code).log("broker.quote.complete")
        return BrokerQuote(ENVIRONMENT, Broker.TOSS, market, exchange.takeIf { market == "OVERSEAS" }, code, currency, found.price,
            null, null, null, null, null, clock.instant())
    }

    private companion object {
        const val ENVIRONMENT = "toss-read"
        val DOMESTIC = Regex("Q?[0-9A-Z]{6}")
        val OVERSEAS = Regex("[A-Z0-9][A-Z0-9.\\-]{0,15}")
        val EXCHANGES = setOf("NAS", "NYS", "AMS")
    }
}
