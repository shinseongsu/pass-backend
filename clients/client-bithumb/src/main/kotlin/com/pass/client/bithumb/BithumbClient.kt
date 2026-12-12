package com.pass.client.bithumb

import java.math.BigDecimal
import java.time.Instant
import tools.jackson.databind.JsonNode

/**
 * One ticker row (현재가-조회). The previous close and the day's volume are counted from **KST 0시** (`prev_closing_price`,
 * `acc_trade_volume` 설명), unlike Upbit's UTC 0시, so the two exchanges' changes are never mixed. Every value is exact.
 */
data class BithumbTicker(
    val market: String,
    val tradePrice: BigDecimal,
    val prevClosingPrice: BigDecimal,
    val openingPrice: BigDecimal,
    val highPrice: BigDecimal,
    val lowPrice: BigDecimal,
    val accTradeVolume: BigDecimal,
    val tradeTimestamp: Instant,
)

data class BithumbOrderbookUnit(val askPrice: BigDecimal, val askSize: BigDecimal, val bidPrice: BigDecimal, val bidSize: BigDecimal)

/** One order book (호가-조회). `timestamp` is when Bithumb made it (ms). No `level` field exists in Bithumb's answer. */
data class BithumbOrderbook(val market: String, val timestamp: Instant, val units: List<BithumbOrderbookUnit>)

/** Current price and order book of one KRW pair, through [BithumbRateGuard]. Pair codes are checked before the network. */
class BithumbClient(private val transport: BithumbTransport, private val guard: BithumbRateGuard) {
    fun ticker(market: String): BithumbTicker {
        val row = row(BithumbEndpoint.TICKER, market)
        return parse {
            BithumbTicker(market, row.decimal("trade_price"), row.decimal("prev_closing_price"), row.decimal("opening_price"),
                row.decimal("high_price"), row.decimal("low_price"), row.decimal("acc_trade_volume"), Instant.ofEpochMilli(row.millis("trade_timestamp")))
        }
    }

    fun orderbook(market: String): BithumbOrderbook {
        val row = row(BithumbEndpoint.ORDERBOOK, market)
        return parse {
            val units = row.get("orderbook_units")?.takeIf { it.isArray } ?: error("orderbook_units")
            BithumbOrderbook(market, Instant.ofEpochMilli(row.millis("timestamp")), units.toList().map {
                BithumbOrderbookUnit(it.decimal("ask_price"), it.decimal("ask_size"), it.decimal("bid_price"), it.decimal("bid_size"))
            })
        }
    }

    private fun row(endpoint: BithumbEndpoint, market: String): JsonNode {
        require(market.matches(PAIR)) { "KRW pair code like KRW-BTC" }
        guard.acquire(endpoint.category)
        val reply = transport.get(endpoint, mapOf("markets" to market))
        guard.observe(endpoint.category, reply.status)
        val body = reply.body
        // The documented error envelope `{"error":{"name","message"}}`, which also comes with HTTP 200 for an unknown pair.
        val error = body?.takeIf { it.isObject }?.get("error")
        if (error != null || reply.status != 200) {
            val name = error?.get("name")?.let { if (it.isNumber) it.asLong().toString() else it.asString() }
            throw when {
                reply.status == 429 -> BithumbFailure(BithumbErrorKind.RATE_LIMITED, 429, 1)
                reply.status == 404 || name == "404" -> BithumbFailure(BithumbErrorKind.INVALID_SYMBOL, reply.status)
                else -> BithumbFailure(BithumbErrorKind.UPSTREAM_HTTP_ERROR, reply.status)
            }
        }
        val rows = body?.takeIf { it.isArray } ?: throw BithumbFailure(BithumbErrorKind.INVALID_RESPONSE, 200)
        return rows.firstOrNull { it.get("market")?.takeIf { m -> m.isString }?.asString() == market }
            ?: throw BithumbFailure(BithumbErrorKind.INVALID_SYMBOL, 200)
    }

    private fun <T> parse(block: () -> T): T = try {
        block()
    } catch (_: IllegalStateException) {
        throw BithumbFailure(BithumbErrorKind.INVALID_RESPONSE, 200)
    }

    private fun JsonNode.decimal(key: String): BigDecimal {
        val node = get(key) ?: error(key)
        return when {
            node.isNumber -> node.decimalValue()
            node.isString -> node.asString().toBigDecimalOrNull() ?: error(key)
            else -> error(key)
        }
    }

    /** The definition types these as `string` (int64) while the example sends a number, so both are read. */
    private fun JsonNode.millis(key: String): Long {
        val node = get(key) ?: error(key)
        return when {
            node.isIntegralNumber -> node.longValue()
            node.isString -> node.asString().toLongOrNull() ?: error(key)
            else -> error(key)
        }
    }

    private companion object {
        val PAIR = Regex("KRW-[A-Z0-9]{1,15}")
    }
}
