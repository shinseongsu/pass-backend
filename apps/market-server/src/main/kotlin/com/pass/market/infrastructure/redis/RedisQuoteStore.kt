package com.pass.market.infrastructure.redis

import com.pass.contracts.redis.MarketQuoteFields as F
import com.pass.contracts.redis.MarketQuoteKeys
import com.pass.contracts.redis.QuoteVisibility
import com.pass.market.application.port.QuoteStore
import com.pass.market.application.port.QuoteWriter
import com.pass.market.domain.OrderBook
import com.pass.market.domain.Quote
import com.pass.market.domain.SymbolKey
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.data.redis.core.script.RedisScript
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/**
 * `market:quote:{market}:{symbol}` hash (04 5장, 5.1; names in contracts `MarketQuoteFields`). Each write is one Lua
 * call: compare (optional), replace all fields and set the 3-day expiry together, so a reader never sees a half-written
 * or expiry-less key (아키텍처 점검 N-8). `visibility` tells risk and account whether the value may reach other users.
 */
@Component
class RedisQuoteStore(private val redis: StringRedisTemplate, private val mapper: JsonMapper) : QuoteStore, QuoteWriter {
    override fun latest(key: SymbolKey): Quote? {
        val fields = redis.opsForHash<String, String>().entries(name(key))
        val price = fields[F.PRICE]?.toBigDecimalOrNull() ?: return null
        return Quote(key, fields[F.CURRENCY].orEmpty(), price, decimal(fields[F.PREV_CLOSE]), decimal(fields[F.OPEN]),
            decimal(fields[F.HIGH]), decimal(fields[F.LOW]), decimal(fields[F.VOLUME]), fields[F.SOURCE_ID] ?: return null,
            fields[F.SOURCE].orEmpty(), fields[F.RECEIVED_AT]?.let(Instant::parse) ?: return null, fields[F.TRADED_AT]?.let(Instant::parse),
            fields[F.ENVIRONMENT], fields[F.EVENT_AT]?.let(Instant::parse), fields[F.STATE])
    }

    override fun save(quote: Quote, shared: Boolean) {
        write(quote, shared, compare = false)
    }

    override fun saveIfNewer(quote: Quote, shared: Boolean): Boolean = write(quote, shared, compare = quote.tradedAt != null)

    override fun verified(key: SymbolKey, at: Instant) {
        redis.execute(SET_IF_EXISTS, listOf(name(key)), F.VERIFIED_AT, time(at), F.STATE, "LIVE")
    }

    override fun state(key: SymbolKey, state: String) {
        redis.execute(SET_IF_EXISTS, listOf(name(key)), F.STATE, state)
    }

    /** `market:orderbook:{market}:{symbol}`, 1 day (04 5장). Levels are `[price, quantity]` string pairs. */
    override fun saveOrderBook(book: OrderBook) {
        val values = mapOf("asks" to mapper.writeValueAsString(book.asks.map { listOf(it.price.toPlainString(), it.quantity.toPlainString()) }),
            "bids" to mapper.writeValueAsString(book.bids.map { listOf(it.price.toPlainString(), it.quantity.toPlainString()) }),
            "tradedAt" to time(book.bookedAt), "receivedAt" to time(Instant.now()), "source" to book.source)
        redis.execute(REPLACE, listOf("market:orderbook:${book.key.market}:${symbol(book.key)}"), *(listOf("0", "", "0", ORDERBOOK_TTL) + values.flatMap { listOf(it.key, it.value) }).toTypedArray())
    }

    private fun write(quote: Quote, shared: Boolean, compare: Boolean): Boolean {
        val values = linkedMapOf(F.PRICE to quote.price.toPlainString(), F.CURRENCY to quote.currency,
            F.PREV_CLOSE to quote.prevClose?.toPlainString(), F.CHANGE to quote.change?.toPlainString(),
            F.CHANGE_RATE to quote.changeRate?.toPlainString(), F.OPEN to quote.open?.toPlainString(), F.HIGH to quote.high?.toPlainString(),
            F.LOW to quote.low?.toPlainString(), F.VOLUME to quote.volume?.toPlainString(), F.TRADED_AT to quote.tradedAt?.let(::time),
            F.EVENT_AT to quote.eventAt?.let(::time), F.RECEIVED_AT to time(quote.fetchedAt), F.VERIFIED_AT to time(quote.fetchedAt),
            F.STATE to "LIVE", F.SOURCE to quote.source, F.SOURCE_ID to quote.sourceId,
            F.VISIBILITY to (if (shared) QuoteVisibility.SHARED else QuoteVisibility.OWNER_ONLY).name, F.ENVIRONMENT to quote.environment)
        val args = listOf(if (compare) "1" else "0", quote.tradedAt?.let(::time).orEmpty(), quote.volume?.toPlainString() ?: "0", QUOTE_TTL) +
            values.filterValues { it != null }.flatMap { listOf(it.key, it.value!!) }
        return redis.execute(REPLACE, listOf(name(quote.key)), *args.toTypedArray()) == 1L
    }

    private fun name(key: SymbolKey) = MarketQuoteKeys.key(key.market.name, symbol(key))

    private fun symbol(key: SymbolKey) = key.id.substringAfter(':')

    private fun decimal(text: String?): BigDecimal? = text?.toBigDecimalOrNull()

    private companion object {
        val QUOTE_TTL = Duration.ofDays(3).seconds.toString()
        val ORDERBOOK_TTL = Duration.ofDays(1).seconds.toString()

        /** Fixed-width UTC times, so the Lua string comparison orders them correctly. */
        private val format = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)
        fun time(at: Instant): String = format.format(at)

        // ARGV: compare(0/1), tradedAt, volume, ttlSeconds, field, value, ... Returns 0 when the stored value is newer.
        val REPLACE: RedisScript<Long> = RedisScript.of(
            """
            if ARGV[1] == '1' then
              local old = redis.call('HMGET', KEYS[1], 'tradedAt', 'volume')
              if old[1] and old[1] ~= '' then
                if ARGV[2] < old[1] then return 0 end
                if ARGV[2] == old[1] and tonumber(ARGV[3]) < (tonumber(old[2]) or 0) then return 0 end
              end
            end
            redis.call('DEL', KEYS[1])
            redis.call('HSET', KEYS[1], unpack(ARGV, 5))
            redis.call('EXPIRE', KEYS[1], tonumber(ARGV[4]))
            return 1
            """.trimIndent(), Long::class.java,
        )

        // Updates fields only on a key that still exists (an expired key stays gone: risk then refuses orders).
        val SET_IF_EXISTS: RedisScript<Long> = RedisScript.of(
            "if redis.call('EXISTS', KEYS[1]) == 1 then redis.call('HSET', KEYS[1], unpack(ARGV)) return 1 end return 0", Long::class.java,
        )
    }
}
