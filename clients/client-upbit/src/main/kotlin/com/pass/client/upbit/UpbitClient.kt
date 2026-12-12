package com.pass.client.upbit

import java.math.BigDecimal
import java.time.Instant
import tools.jackson.databind.JsonNode

/**
 * One `Ticker` (list-tickers). The previous close and the day's open, high, low and volume are counted from
 * **UTC 0시 (KST 09시)**, not KST midnight (`prev_closing_price`, `acc_trade_volume` 설명). Every value is exact.
 */
data class UpbitTicker(
    val market: String,
    val tradePrice: BigDecimal,
    val prevClosingPrice: BigDecimal,
    val openingPrice: BigDecimal,
    val highPrice: BigDecimal,
    val lowPrice: BigDecimal,
    val accTradeVolume: BigDecimal,
    val tradeTimestamp: Instant,
)

/** One `orderbook_units` row: the n-th best ask and bid. */
data class UpbitOrderbookUnit(val askPrice: BigDecimal, val askSize: BigDecimal, val bidPrice: BigDecimal, val bidSize: BigDecimal)

/** One `Orderbook` (list-orderbooks). `timestamp` is the request time on Upbit's side (ms). */
data class UpbitOrderbook(val market: String, val timestamp: Instant, val units: List<UpbitOrderbookUnit>)

/**
 * One `Market` of list-trading-pairs with `is_details=true`: [warning] = `market_event.warning` (유의 종목), [cautions] =
 * the `market_event.caution` keys that are true (주의 종목: PRICE_FLUCTUATIONS, TRADING_VOLUME_SOARING, ...).
 */
data class UpbitPair(val market: String, val koreanName: String, val englishName: String?, val warning: Boolean, val cautions: List<String>)

/** Current price and order book of one KRW pair, through [UpbitRateGuard]. Pair codes are checked before the network. */
class UpbitClient(private val transport: UpbitTransport, private val guard: UpbitRateGuard) {
    /** Every pair Upbit lists now, KRW pairs only (19-d C-11). One `market` group call. */
    fun krwPairs(): List<UpbitPair> {
        guard.acquire(UpbitEndpoint.MARKET_ALL.rateGroup)
        val reply = transport.get(UpbitEndpoint.MARKET_ALL, mapOf("is_details" to "true"))
        guard.observe(UpbitEndpoint.MARKET_ALL.rateGroup, reply.status, reply.remainingReq)
        when (reply.status) {
            200 -> Unit
            418 -> throw UpbitFailure(UpbitErrorKind.BLOCKED, 418, guard.blockedFor()?.seconds)
            429 -> throw UpbitFailure(UpbitErrorKind.RATE_LIMITED, 429, 1)
            else -> throw UpbitFailure(UpbitErrorKind.UPSTREAM_HTTP_ERROR, reply.status)
        }
        val rows = reply.body?.takeIf { it.isArray } ?: throw UpbitFailure(UpbitErrorKind.INVALID_RESPONSE, 200)
        return rows.mapNotNull { row ->
            val market = row.get("market")?.takeIf { it.isString }?.asString()?.takeIf { it.matches(PAIR) } ?: return@mapNotNull null
            val name = row.get("korean_name")?.takeIf { it.isString }?.asString()?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val event = row.get("market_event")
            val caution = event?.get("caution")
            val cautions = caution?.propertyNames()?.filter { caution.get(it)?.asBoolean() == true }?.sorted().orEmpty()
            UpbitPair(market, name, row.get("english_name")?.takeIf { it.isString }?.asString(), event?.get("warning")?.asBoolean() == true, cautions)
        }
    }

    fun ticker(market: String): UpbitTicker {
        val row = row(UpbitEndpoint.TICKER, mapOf("markets" to checked(market)), market)
        return try {
            UpbitTicker(market, row.decimal("trade_price"), row.decimal("prev_closing_price"), row.decimal("opening_price"),
                row.decimal("high_price"), row.decimal("low_price"), row.decimal("acc_trade_volume"), Instant.ofEpochMilli(row.long("trade_timestamp")))
        } catch (_: IllegalStateException) {
            throw UpbitFailure(UpbitErrorKind.INVALID_RESPONSE, 200)
        }
    }

    /** [count] pairs of levels (list-orderbooks `count`, default 30). No `level` grouping: the plain order book. */
    fun orderbook(market: String, count: Int): UpbitOrderbook {
        require(count in 1..30) { "count 1~30" }
        val row = row(UpbitEndpoint.ORDERBOOK, mapOf("markets" to checked(market), "count" to count.toString()), market)
        return try {
            val units = row.get("orderbook_units")?.takeIf { it.isArray } ?: error("orderbook_units")
            UpbitOrderbook(market, Instant.ofEpochMilli(row.long("timestamp")), units.toList().map {
                UpbitOrderbookUnit(it.decimal("ask_price"), it.decimal("ask_size"), it.decimal("bid_price"), it.decimal("bid_size"))
            })
        } catch (_: IllegalStateException) {
            throw UpbitFailure(UpbitErrorKind.INVALID_RESPONSE, 200)
        }
    }

    private fun row(endpoint: UpbitEndpoint, query: Map<String, String>, market: String): JsonNode {
        guard.acquire(endpoint.rateGroup)
        val reply = transport.get(endpoint, query)
        guard.observe(endpoint.rateGroup, reply.status, reply.remainingReq)
        when (reply.status) {
            200 -> Unit
            404 -> throw UpbitFailure(UpbitErrorKind.INVALID_SYMBOL, 404)
            418 -> throw UpbitFailure(UpbitErrorKind.BLOCKED, 418, guard.blockedFor()?.seconds)
            429 -> throw UpbitFailure(UpbitErrorKind.RATE_LIMITED, 429, 1)
            else -> throw UpbitFailure(UpbitErrorKind.UPSTREAM_HTTP_ERROR, reply.status)
        }
        val rows = reply.body?.takeIf { it.isArray } ?: throw UpbitFailure(UpbitErrorKind.INVALID_RESPONSE, 200)
        return rows.firstOrNull { it.get("market")?.takeIf { m -> m.isString }?.asString() == market }
            ?: throw UpbitFailure(UpbitErrorKind.INVALID_SYMBOL, 200)
    }

    private fun checked(market: String): String {
        require(market.matches(PAIR)) { "KRW pair code like KRW-BTC" }
        return market
    }

    private fun JsonNode.decimal(key: String): BigDecimal {
        val node = get(key) ?: error(key)
        return when {
            node.isNumber -> node.decimalValue()
            node.isString -> node.asString().toBigDecimalOrNull() ?: error(key)
            else -> error(key)
        }
    }

    private fun JsonNode.long(key: String): Long {
        val node = get(key) ?: error(key)
        return if (node.isIntegralNumber) node.longValue() else error(key)
    }

    private companion object {
        val PAIR = Regex("KRW-[A-Z0-9]{1,15}")
    }
}
