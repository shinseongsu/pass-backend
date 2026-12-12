package com.pass.market

import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SymbolKey
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class SymbolKeyTest {
    @Test
    fun `keys follow 04 6_1 and accept instrument-server exchange codes`() {
        assertThat(SymbolKey.of("domestic", "005930")?.id).isEqualTo("DOMESTIC:005930")
        assertThat(SymbolKey.of("DOMESTIC", "Q500001")?.symbol).isEqualTo("Q500001")
        assertThat(SymbolKey.of("OVERSEAS", "NASD.AAPL")).isEqualTo(SymbolKey(QuoteMarket.OVERSEAS, "NAS", "AAPL"))
        assertThat(SymbolKey.of("OVERSEAS", "nys.brk.b")?.id).isEqualTo("OVERSEAS:NYS.BRK.B")
        assertThat(SymbolKey.parse("OVERSEAS:AMEX.SPY")?.exchange).isEqualTo("AMS")
        assertThat(SymbolKey.of("crypto", "krw-btc")).isEqualTo(SymbolKey(QuoteMarket.CRYPTO, null, "KRW-BTC"))
        assertThat(SymbolKey.parse("CRYPTO:KRW-ETH")?.id).isEqualTo("CRYPTO:KRW-ETH")
    }

    @Test
    fun `malformed keys are refused`() {
        listOf("DOMESTIC" to "5930", "DOMESTIC" to "../etc", "OVERSEAS" to "AAPL", "OVERSEAS" to "TSE.7203", "LIVE" to "005930",
            "CRYPTO" to "BTC-ETH", "CRYPTO" to "KRW-BTC,KRW-ETH", "CRYPTO" to "005930", "DOMESTIC" to "KRW-BTC")
            .forEach { (market, symbol) -> assertThat(SymbolKey.of(market, symbol)).isNull() }
        assertThat(SymbolKey.parse("005930")).isNull()
    }
}
