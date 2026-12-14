package com.pass.market

import com.pass.contracts.ContractExamples
import com.pass.contracts.internal.broker.PriceBar
import com.pass.market.application.BarFeed
import com.pass.market.application.BarService
import com.pass.market.application.MarketLog
import com.pass.market.application.QuoteUnavailable
import com.pass.market.application.port.FeedFailureKind
import com.pass.market.application.port.QuoteFeedFailure
import com.pass.market.application.port.SourceSettings
import com.pass.market.domain.QuoteMarket
import com.pass.market.domain.SourceSetting
import com.pass.market.domain.SymbolKey
import com.pass.market.infrastructure.broker.KisBarFeed
import com.pass.support.internalapi.InternalClient
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper

/** 04 6.3 과거 봉: only sources allowed for the owner's own calculations, the next one when one fails. Fakes only. */
class BarServiceTest {
    private val asked = mutableListOf<String>()
    private val down = mutableSetOf<String>()
    private val day = LocalDate.of(2026, 12, 11)
    private val bar = PriceBar(Instant.parse("2026-12-10T15:00:00Z"), day, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.TEN)

    private inner class Fake(override val sourceId: String) : BarFeed {
        override fun bars(key: SymbolKey, interval: String, from: LocalDate, to: LocalDate): Pair<String, List<PriceBar>> {
            asked += sourceId
            if (sourceId in down) throw QuoteFeedFailure(FeedFailureKind.UNAVAILABLE, sourceId, "RATE_LIMITED")
            return "KRW" to listOf(bar)
        }
    }

    private fun setting(id: String, priority: Int, markets: Set<QuoteMarket>, shared: Boolean = false) =
        SourceSetting(id, priority, true, shared, emptySet(), id.lowercase(), false, markets)

    private val settings = SourceSettings {
        listOf(setting("TOSS", 0, QuoteMarket.STOCKS, shared = true), setting("KIS", 1, QuoteMarket.STOCKS),
            setting("UPBIT", 1, setOf(QuoteMarket.CRYPTO)), setting("BITHUMB", 2, setOf(QuoteMarket.CRYPTO)))
    }
    private val service = BarService(listOf(Fake("TOSS"), Fake("KIS"), Fake("UPBIT")), settings, MarketLog())

    @Test
    fun `Toss is never asked even first in order, and the answer is OWNER_ONLY`() {
        val answer = service.bars(SymbolKey.of("DOMESTIC", "005930")!!, "1d", day.minusDays(30), day)
        assertThat(asked).containsExactly("KIS")
        assertThat(answer.source to answer.visibility).isEqualTo("KIS" to "OWNER_ONLY")
        assertThat(answer.symbol).isEqualTo("005930")
    }

    @Test
    fun `a failing source leaves no next one without a bar feed, and ranges are checked first`() {
        down += "UPBIT"
        assertThatThrownBy { service.bars(SymbolKey.of("CRYPTO", "KRW-BTC")!!, "1m", day.minusDays(1), day) }
            .isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.code).isEqualTo("BARS_UNAVAILABLE") }
        assertThat(asked).containsExactly("UPBIT")
        assertThatThrownBy { service.bars(SymbolKey.of("CRYPTO", "KRW-BTC")!!, "1m", day.minusDays(3), day) }
            .isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.code).isEqualTo("INVALID_RANGE") }
        assertThatThrownBy { service.bars(SymbolKey.of("DOMESTIC", "005930")!!, "1w", day, day) }
            .isInstanceOfSatisfying(QuoteUnavailable::class.java) { assertThat(it.code).isEqualTo("INTERVAL_NOT_SUPPORTED") }
        assertThat(asked).hasSize(1)
    }

    @Test
    fun `the KIS feed reads the shared contract example`() {
        val mapper = JsonMapper.builder().findAndAddModules().build()
        val feed = KisBarFeed(object : InternalClient {
            override val target = "broker-kis-bars"
            override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T {
                assertThat(path).isEqualTo("/internal/v1/broker/bars/DOMESTIC/005930")
                assertThat(query["interval"]).isEqualTo("1d")
                return mapper.readValue(ContractExamples.internal("broker-kis-server", "bars"), type)
            }
            override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = error("unused")
        })
        val (currency, bars) = feed.bars(SymbolKey.of("DOMESTIC", "005930")!!, "1d", LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11))
        assertThat(currency).isEqualTo("KRW")
        assertThat(bars.map { it.close.toPlainString() }).containsExactly("71000", "71800")
    }
}
