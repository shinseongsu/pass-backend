package com.pass.market

import com.pass.market.application.CryptoPairInfo
import com.pass.market.application.CryptoPairService
import com.pass.market.application.QuoteUnavailable
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.Channel
import com.pass.market.domain.Feed
import com.pass.market.domain.Holder
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 19-d: coins stream from broker-upbit, never through broker-kis; coin names follow the Upbit source's visibility (C-13). */
class CryptoRealtimeTest {
    private val clock = MutableClock(Instant.parse("2026-12-12T15:00:00Z"))
    private val btc = Feed(SymbolKey.of("CRYPTO", "KRW-BTC")!!, Channel.QUOTE)
    private val samsung = Feed(SymbolKey.of("DOMESTIC", "005930")!!, Channel.QUOTE)
    private val upbit = SourceSetting("UPBIT", 1, true, false, setOf("owner"), "업비트", markets = setOf(QuoteMarket.CRYPTO))
    private val settings = SourceSettings { listOf(upbit) }

    @Test
    fun `a coin on screen is REALTIME and never sent to broker-kis`() {
        val broker = FakeBroker()
        val manager = manager(broker, clock)
        manager.replace(Holder(Holder.Type.VIEWER, "s1"), listOf(btc, samsung))
        assertEquals(listOf(samsung), broker.sent.last())
        assertEquals("REALTIME", manager.mode(btc))
        assertEquals(com.pass.core.Market.CRYPTO, QuoteMarket.CRYPTO.core)
    }

    @Test
    fun `coin names only for users who may see Upbit, the coin check uses instrument's list`() {
        val listed = listOf(CryptoPairInfo("KRW-BTC", "비트코인", "Bitcoin", false, emptyList()))
        val service = CryptoPairService({ listed }, settings)
        assertEquals(listed, service.list("owner"))
        assertEquals("NO_SHAREABLE_SOURCE", assertFailsWith<QuoteUnavailable> { service.list("someone-else") }.code)
        assertTrue(service.known(btc.key))
        assertFalse(service.known(SymbolKey.of("CRYPTO", "KRW-ZZZZZ")!!))
        assertTrue(service.known(samsung.key))
        // instrument silent: the shape check alone decides
        assertTrue(CryptoPairService({ null }, settings).known(SymbolKey.of("CRYPTO", "KRW-ZZZZZ")!!))
    }
}
