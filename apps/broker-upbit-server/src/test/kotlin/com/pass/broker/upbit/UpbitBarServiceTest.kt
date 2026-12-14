package com.pass.broker.upbit

import com.pass.broker.upbit.application.UpbitBarService
import com.pass.broker.upbit.application.UpbitCandles
import com.pass.broker.upbit.application.UpbitQuoteFailure
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.PriceBar
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows

class UpbitBarServiceTest {
    private val asked = mutableListOf<List<Any>>()
    private val service = UpbitBarService(object : UpbitCandles {
        override fun candles(symbol: String, minute: Boolean, from: Instant, to: Instant, maxCalls: Int): List<PriceBar> {
            asked += listOf(symbol, minute, from, to, maxCalls)
            return emptyList()
        }
    })

    @Test
    fun `days are Seoul dates and minute ranges are at most three days`() {
        service.bars("CRYPTO", "krw-btc", "1d", "2026-01-01", "2026-12-11")
        service.bars("CRYPTO", "KRW-BTC", "1m", "2026-12-09", "2026-12-11")
        assertEquals(listOf("KRW-BTC", false, Instant.parse("2025-12-31T15:00:00Z"), Instant.parse("2026-12-11T15:00:00Z"), 3), asked[0])
        assertEquals(listOf("KRW-BTC", true, Instant.parse("2026-12-08T15:00:00Z"), Instant.parse("2026-12-11T15:00:00Z"), 23), asked[1])
    }

    @Test
    fun `bad pairs, intervals and ranges never reach Upbit`() {
        val cases = listOf(
            listOf("DOMESTIC", "KRW-BTC", "1d", "2026-12-01", "2026-12-11") to BrokerErrorCode.INVALID_SYMBOL,
            listOf("CRYPTO", "KRW-BTC", "1w", "2026-12-01", "2026-12-11") to BrokerErrorCode.INTERVAL_NOT_SUPPORTED,
            listOf("CRYPTO", "KRW-BTC", "1m", "2026-12-01", "2026-12-11") to BrokerErrorCode.INVALID_RANGE,
            listOf("CRYPTO", "KRW-BTC", "1d", "2026-12-11", "2026-12-01") to BrokerErrorCode.INVALID_RANGE,
        )
        for ((input, code) in cases) {
            assertEquals(code, assertThrows<UpbitQuoteFailure> { service.bars(input[0], input[1], input[2], input[3], input[4]) }.code)
        }
        assertEquals(0, asked.size)
    }
}
