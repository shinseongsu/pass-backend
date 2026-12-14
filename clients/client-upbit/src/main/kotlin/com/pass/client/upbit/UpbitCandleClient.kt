package com.pass.client.upbit

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import tools.jackson.databind.JsonNode

/**
 * One candle (list-candles-days·list-candles-minutes). [startUtc]: `candle_date_time_utc`; [startKst]: `candle_date_time_kst`
 * (a day candle starts at KST 09시 = UTC 0시). Prices `opening_price`, `high_price`, `low_price`, `trade_price` (종가). A
 * period without trades has no candle (문서 "캔들은 해당 시간대에 체결이 발생한 경우에만 생성").
 */
data class UpbitCandle(val startUtc: Instant, val startKst: LocalDateTime, val open: BigDecimal, val high: BigDecimal, val low: BigDecimal,
                       val close: BigDecimal)

/**
 * Candles of one KRW pair between two instants, oldest first (18단계 백테스트). Upbit gives at most 200 a call before
 * `to` (exclusive), newest first, so `to` moves to the oldest candle received, at most [maxCalls] times. When this side's
 * `candle` group count is used up it waits [pause] and asks again (at most three times), so a long range never trips 429.
 */
class UpbitCandleClient(
    private val transport: UpbitTransport,
    private val guard: UpbitRateGuard,
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
) {
    enum class Size(val endpoint: UpbitEndpoint) { DAY(UpbitEndpoint.CANDLES_DAYS), MINUTE(UpbitEndpoint.CANDLES_MINUTES_1) }

    fun candles(market: String, size: Size, from: Instant, to: Instant, maxCalls: Int): List<UpbitCandle> {
        require(market.matches(PAIR)) { "KRW pair code like KRW-BTC" }
        val found = sortedMapOf<Instant, UpbitCandle>()
        var end = to
        repeat(maxCalls) {
            val page = page(size.endpoint, mapOf("market" to market, "to" to end.toString(), "count" to COUNT.toString()))
            page.filter { !it.startUtc.isBefore(from) && it.startUtc.isBefore(to) }.forEach { found[it.startUtc] = it }
            val oldest = page.minOfOrNull { it.startUtc } ?: return found.values.toList()
            if (page.size < COUNT || !oldest.isAfter(from)) return found.values.toList()
            end = oldest
        }
        return found.values.toList()
    }

    private fun page(endpoint: UpbitEndpoint, query: Map<String, String>): List<UpbitCandle> {
        var waits = 0
        while (true) {
            try {
                guard.acquire(endpoint.rateGroup)
            } catch (failure: UpbitFailure) {
                if (failure.kind != UpbitErrorKind.RATE_LIMITED || waits++ >= 3) throw failure
                pause(1_000L * (failure.retryAfterSeconds ?: 1))
                continue
            }
            val reply = transport.get(endpoint, query)
            guard.observe(endpoint.rateGroup, reply.status, reply.remainingReq)
            when (reply.status) {
                200 -> return read(reply.body)
                404 -> throw UpbitFailure(UpbitErrorKind.INVALID_SYMBOL, 404)
                418 -> throw UpbitFailure(UpbitErrorKind.BLOCKED, 418, guard.blockedFor()?.seconds)
                429 -> if (waits++ >= 3) throw UpbitFailure(UpbitErrorKind.RATE_LIMITED, 429, 1) else pause(1_000)
                else -> throw UpbitFailure(UpbitErrorKind.UPSTREAM_HTTP_ERROR, reply.status)
            }
        }
    }

    private fun read(body: JsonNode?): List<UpbitCandle> {
        val rows = body?.takeIf { it.isArray } ?: throw UpbitFailure(UpbitErrorKind.INVALID_RESPONSE, 200)
        return try {
            rows.toList().map {
                UpbitCandle(LocalDateTime.parse(it.text("candle_date_time_utc")).toInstant(ZoneOffset.UTC), LocalDateTime.parse(it.text("candle_date_time_kst")),
                    it.decimal("opening_price"), it.decimal("high_price"), it.decimal("low_price"), it.decimal("trade_price"))
            }
        } catch (_: RuntimeException) {
            throw UpbitFailure(UpbitErrorKind.INVALID_RESPONSE, 200)
        }
    }

    private fun JsonNode.text(key: String): String = get(key)?.takeIf { it.isString }?.asString() ?: error(key)

    private fun JsonNode.decimal(key: String): BigDecimal {
        val node = get(key) ?: error(key)
        return when {
            node.isNumber -> node.decimalValue()
            node.isString -> node.asString().toBigDecimalOrNull() ?: error(key)
            else -> error(key)
        }
    }

    private companion object {
        const val COUNT = 200
        val PAIR = Regex("KRW-[A-Z0-9]{1,15}")
    }
}
