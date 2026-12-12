package com.pass.account.infrastructure.redis

import com.pass.account.application.copy.CopyLog
import com.pass.account.application.port.LivePrices
import com.pass.account.domain.Holding
import com.pass.account.domain.copy.LivePrice
import com.pass.contracts.redis.MarketQuoteFields as F
import com.pass.contracts.redis.MarketQuoteKeys
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.contracts.redis.QuoteState
import com.pass.contracts.redis.QuoteVisibility
import java.time.Instant
import org.springframework.data.redis.core.StringRedisTemplate

/**
 * Redis `market:quote:*` (04 5.1), read only (ACL `%R~market:quote:*`). Filtered by source, not by `visibility` alone
 * (사용자 결정 2026-12-09, 아키텍처 G-1): market stores a key owner's Toss price there as OWNER_ONLY, and Toss may never
 * value anyone's account. Only `state=LIVE` counts. A failing Redis = no live prices (the snapshot's stay).
 */
class RedisLivePrices(
    private val redis: StringRedisTemplate,
    private val sources: Map<String, Boolean>,
    private val log: CopyLog,
) : LivePrices {
    override fun forOwnAccount(market: String, holdings: List<Holding>): Map<String, LivePrice> = holdings.mapNotNull { holding ->
        val key = MarketQuoteKeys.key(market, quoteSymbol(market, holding.exchange, holding.symbol) ?: return@mapNotNull null)
        val fields = try {
            redis.opsForHash<String, String>().entries(key)
        } catch (failure: RuntimeException) {
            log.warn("account.quote.read-failed", "market" to market, "errorClass" to failure.javaClass.simpleName)
            return emptyMap()
        }
        if (fields[F.STATE] != QuoteState.LIVE.name) return@mapNotNull null
        if (!OwnAccountQuoteUse.allows(fields[F.SOURCE_ID], fields[F.VISIBILITY], sources)) return@mapNotNull null
        val price = fields[F.PRICE]?.toBigDecimalOrNull()?.takeIf { it.signum() > 0 } ?: return@mapNotNull null
        val tradedAt = fields[F.TRADED_AT]?.let { runCatching { Instant.parse(it) }.getOrNull() } ?: return@mapNotNull null
        holding.symbol to LivePrice(price, fields[F.CHANGE_RATE]?.toBigDecimalOrNull(), tradedAt,
            fields[F.VISIBILITY] == QuoteVisibility.SHARED.name)
    }.toMap()

    private fun quoteSymbol(market: String, exchange: String, symbol: String): String? =
        if (market != "OVERSEAS") symbol else EXCHANGES[exchange]?.let { "$it.$symbol" }

    private companion object {
        /** Holding exchange codes (instrument, 4 letters) → quote keys (04 6.1, 3 letters), as risk does. */
        val EXCHANGES = mapOf("NASD" to "NAS", "NYSE" to "NYS", "AMEX" to "AMS", "NAS" to "NAS", "NYS" to "NYS", "AMS" to "AMS")
    }
}
