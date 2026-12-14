package com.pass.broker.upbit.application

import com.pass.contracts.internal.broker.BarIntervals
import com.pass.contracts.internal.broker.BrokerBars
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.CryptoQuotes
import com.pass.contracts.internal.broker.PriceBar
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.support.logging.field
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/** Upbit candles behind a port (list-candles-days·list-candles-minutes); oldest first. */
interface UpbitCandles {
    fun candles(symbol: String, minute: Boolean, from: Instant, to: Instant, maxCalls: Int): List<PriceBar>
}

/**
 * Past bars of one KRW pair for market-server (06 6-6 봉, 18단계 백테스트). Days are Seoul dates: a day candle starts at
 * KST 09시 and belongs to that date. At most a year of day candles (2 calls) or three days of minute candles (22 calls).
 */
@Service
class UpbitBarService(private val candles: UpbitCandles) {
    private val log = LoggerFactory.getLogger("broker.upbit")

    fun bars(market: String, symbol: String, interval: String, from: String, to: String): BrokerBars {
        val code = symbol.trim().uppercase()
        if (market != CryptoQuotes.MARKET || !code.matches(CryptoQuotes.PAIR)) throw UpbitQuoteFailure(BrokerErrorCode.INVALID_SYMBOL)
        if (interval !in BarIntervals.ALL) throw UpbitQuoteFailure(BrokerErrorCode.INTERVAL_NOT_SUPPORTED)
        val minute = interval == BarIntervals.MINUTE
        val (start, end) = try { LocalDate.parse(from) to LocalDate.parse(to) } catch (_: DateTimeParseException) {
            throw UpbitQuoteFailure(BrokerErrorCode.INVALID_RANGE)
        }
        if (start.isAfter(end) || start.plusDays(if (minute) MAX_MINUTE_DAYS else MAX_DAYS).isBefore(end)) {
            throw UpbitQuoteFailure(BrokerErrorCode.INVALID_RANGE)
        }
        val bars = candles.candles(code, minute, start.atStartOfDay(SEOUL).toInstant(), end.plusDays(1).atStartOfDay(SEOUL).toInstant(),
            if (minute) MINUTE_CALLS else DAY_CALLS)
        log.atInfo().field("event", "broker.bars.complete").field("result", "success").field("broker", "UPBIT").field("symbol", code)
            .field("interval", interval).field("count", bars.size).log("broker.bars.complete")
        return BrokerBars(Broker.UPBIT, CryptoQuotes.MARKET, null, code, interval, Currency.KRW, bars)
    }

    private companion object {
        val SEOUL: ZoneId = ZoneId.of("Asia/Seoul")
        const val MAX_DAYS = 366L
        const val MAX_MINUTE_DAYS = 2L
        const val DAY_CALLS = 3
        const val MINUTE_CALLS = 23
    }
}
