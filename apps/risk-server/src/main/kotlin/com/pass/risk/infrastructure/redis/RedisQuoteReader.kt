package com.pass.risk.infrastructure.redis

import com.pass.contracts.redis.MarketQuoteFields as F
import com.pass.contracts.redis.MarketQuoteKeys
import com.pass.core.Market
import com.pass.risk.application.RiskLog
import com.pass.risk.application.port.QuoteReader
import com.pass.risk.domain.QuoteFacts
import java.time.Instant
import org.springframework.data.redis.core.StringRedisTemplate

/**
 * Reads `market:quote:{market}:{symbol}` (04 5.1) with the shared field names. The account may read only `market:quote:*`
 * (Redis ACL). A missing key, a broken value or a slow Redis is "no quote" (QUOTE_UNAVAILABLE): never guess a price.
 * `visibility` is not a reason here: the price is used for checks and never put on a screen or in a message (보안 L-9).
 */
class RedisQuoteReader(private val redis: StringRedisTemplate, private val log: RiskLog) : QuoteReader {
    override fun latest(market: Market, exchange: String, symbol: String): QuoteFacts? {
        // Domestic and coin keys are the symbol itself (04 6.1: `CRYPTO:KRW-BTC`); US keys carry the 3-letter exchange.
        val key = MarketQuoteKeys.key(market.name, if (market != Market.OVERSEAS) symbol else "${EXCHANGES[exchange] ?: return null}.$symbol")
        val fields = try {
            redis.opsForHash<String, String>().entries(key)
        } catch (failure: RuntimeException) {
            log.warn("risk.quote.read-failed", "market" to market.name, "errorClass" to failure.javaClass.simpleName)
            return null
        }
        val price = fields[F.PRICE]?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return null
        val verified = (fields[F.VERIFIED_AT] ?: fields[F.RECEIVED_AT])?.let { runCatching { Instant.parse(it) }.getOrNull() }
        return QuoteFacts(price, fields[F.CURRENCY] ?: return null, fields[F.STATE] ?: "STALE", verified)
    }

    private companion object {
        /** Order exchange codes (instrument, 4 letters) → quote keys (04 6.1, 3 letters). */
        val EXCHANGES = mapOf("NASD" to "NAS", "NYSE" to "NYS", "AMEX" to "AMS", "NAS" to "NAS", "NYS" to "NYS", "AMS" to "AMS")
    }
}
