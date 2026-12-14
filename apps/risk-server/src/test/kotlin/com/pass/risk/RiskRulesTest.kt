package com.pass.risk

import com.pass.contracts.internal.risk.RiskRejectCodes as Code
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.risk.domain.AccountFacts
import com.pass.risk.domain.CheckFacts
import com.pass.risk.domain.InstrumentFacts
import com.pass.risk.domain.TickStep
import com.pass.risk.domain.LimitReservation
import com.pass.risk.domain.OrderFacts
import com.pass.risk.domain.QuoteFacts
import com.pass.risk.domain.RiskLimits
import com.pass.risk.domain.RiskRules
import com.pass.risk.domain.StrategyLimits
import com.pass.risk.domain.StrategyUsage
import com.pass.risk.domain.UsageFacts
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 05 6-7 rules one by one (1~14) and the 6-8 reservation table. */
class RiskRulesTest {
    private val now = Instant.parse("2026-12-09T01:00:10Z")
    private val limits = RiskLimits(BigDecimal("1000000"), BigDecimal("1000"), 3, BigDecimal("2000000"), BigDecimal("5"), 10, BigDecimal("5"))
    private val quote = QuoteFacts(BigDecimal("70000"), "KRW", "LIVE", now.minusSeconds(2))
    private val buy = OrderFacts("kr-virtual", Side.BUY, OrderType.LIMIT, BigDecimal("10"), BigDecimal("70000"), "KRW")

    // KRX stock bands around the test prices (seed V2): 50,000~200,000 moves by 100, 200,000~500,000 by 500.
    private val krx = InstrumentFacts.Known(listed = true, halted = false, bands = listOf(
        TickStep(BigDecimal("20000"), BigDecimal("50000"), BigDecimal("50")),
        TickStep(BigDecimal("50000"), BigDecimal("200000"), BigDecimal("100")),
        TickStep(BigDecimal("200000"), BigDecimal("500000"), BigDecimal("500"))))

    private fun facts(order: OrderFacts = buy, kill: Boolean = false, open: Boolean? = true, q: QuoteFacts? = quote,
                      fx: BigDecimal? = BigDecimal.ONE, used: UsageFacts = UsageFacts(0, BigDecimal.ZERO),
                      instrument: InstrumentFacts = krx, account: AccountFacts? = healthy) =
        CheckFacts(order, kill, open, q, fx, used, limits, now, requireSession = true, instrument = instrument, account = account,
            symbol = "005930")

    // 10,000,000 KRW account, 1,000,000 already in 005930, a small gain today, answered a minute ago.
    private val healthy = AccountFacts(BigDecimal("10000000"), BigDecimal("10000"), mapOf("005930" to BigDecimal("1000000")),
        now.minusSeconds(60), stale = false)

    @Test
    fun `a strategy order also meets the strategy's own amount, count and daily buy limits`() {
        val strategyLimits = StrategyLimits(BigDecimal("1000000"), 20, BigDecimal("1500000"))
        fun strategy(count: Int, bought: String) = facts().copy(strategy = StrategyUsage(strategyLimits, count, BigDecimal(bought)))
        assertNull(RiskRules.refusal(strategy(19, "0")))
        assertEquals(Code.STRATEGY_DAILY_COUNT_EXCEEDED, RiskRules.refusal(strategy(20, "0")))
        // 700,000 now + 900,000 earlier > 1,500,000; a sell is never held by the buy amount.
        assertEquals(Code.STRATEGY_DAILY_AMOUNT_EXCEEDED, RiskRules.refusal(strategy(1, "900000")))
        val sell = strategy(1, "900000").copy(order = buy.copy(side = Side.SELL))
        assertNull(RiskRules.refusal(sell))
        val small = strategy(0, "0").copy(strategy = StrategyUsage(strategyLimits.copy(maxOrderAmountKrw = BigDecimal("500000")), 0, BigDecimal.ZERO))
        assertEquals(Code.STRATEGY_ORDER_AMOUNT_EXCEEDED, RiskRules.refusal(small))
        // The account's own count still comes first.
        assertEquals(Code.DAILY_COUNT_EXCEEDED, RiskRules.refusal(strategy(0, "0").copy(usage = UsageFacts(3, BigDecimal.ZERO))))
    }

    @Test
    fun `buys need a fresh account snapshot, stop at the daily loss and the weight of one symbol (11, 12)`() {
        val sell = buy.copy(side = Side.SELL)
        // No snapshot, a stale one or one older than 5 minutes: no buy, but sells go on.
        assertEquals(Code.SNAPSHOT_STALE, RiskRules.refusal(facts(account = null)))
        assertEquals(Code.SNAPSHOT_STALE, RiskRules.refusal(facts(account = healthy.copy(stale = true))))
        assertEquals(Code.SNAPSHOT_STALE, RiskRules.refusal(facts(account = healthy.copy(asOf = now.minusSeconds(300)))))
        assertNull(RiskRules.refusal(facts(sell, account = null)))
        // 11: loss reaching -300,000 stops buys; selling is still allowed.
        val losing = healthy.copy(dailyPnlKrw = BigDecimal("-300000"))
        assertEquals(Code.DAILY_LOSS_REACHED, RiskRules.refusal(facts(account = losing)))
        assertNull(RiskRules.refusal(facts(sell, account = losing)))
        assertNull(RiskRules.refusal(facts(account = healthy.copy(dailyPnlKrw = BigDecimal("-299999")))))
        // 12: 1,000,000 held + 700,000 bought = 17% of 10,000,000; with 1,400,000 pending it is 31% (> 30%).
        assertNull(RiskRules.refusal(facts()))
        assertEquals(Code.CONCENTRATION_EXCEEDED,
            RiskRules.refusal(facts(used = UsageFacts(0, BigDecimal.ZERO, pendingBuyKrw = BigDecimal("1400000")))))
        assertNull(RiskRules.refusal(facts(used = UsageFacts(0, BigDecimal.ZERO, pendingBuyKrw = BigDecimal("1300000")))))
    }

    @Test
    fun `unknown, delisted and halted instruments and off-tick prices are refused (3, 5)`() {
        assertEquals(Code.KILL_SWITCH_ON, RiskRules.refusal(facts(kill = true, instrument = InstrumentFacts.Unknown)))
        assertEquals(Code.INSTRUMENT_UNKNOWN, RiskRules.refusal(facts(instrument = InstrumentFacts.Unknown, open = false)))
        assertEquals(Code.INSTRUMENT_UNKNOWN, RiskRules.refusal(facts(instrument = InstrumentFacts.Unavailable)))
        assertEquals(Code.INSTRUMENT_UNKNOWN, RiskRules.refusal(facts(instrument = krx.copy(listed = false))))
        assertEquals(Code.INSTRUMENT_HALTED, RiskRules.refusal(facts(instrument = krx.copy(halted = true))))
        assertEquals(Code.TICK_SIZE_INVALID, RiskRules.refusal(facts(buy.copy(price = BigDecimal("70050")))))
        assertEquals(Code.TICK_SIZE_INVALID, RiskRules.refusal(facts(buy.copy(price = BigDecimal("70000.5")))))
        // No band for the price: cannot check, so refuse. Market orders have no price to check.
        assertEquals(Code.TICK_SIZE_INVALID, RiskRules.refusal(facts(instrument = krx.copy(bands = emptyList()))))
        assertNull(RiskRules.refusal(facts(buy.copy(orderType = OrderType.MARKET, price = null), instrument = krx.copy(bands = emptyList()))))
        assertNull(RiskRules.refusal(facts(buy.copy(price = BigDecimal("70100")))))
        // Band edges: 50,000 belongs to the 100-won band.
        assertEquals(true, RiskRules.onTick(BigDecimal("50000"), krx.bands))
        assertEquals(false, RiskRules.onTick(BigDecimal("50050"), krx.bands))
        assertEquals(true, RiskRules.onTick(BigDecimal("49950"), krx.bands))
    }

    @Test
    fun `the same order five times in the window blocks the next one, buy or sell (13)`() {
        assertNull(RiskRules.refusal(facts(used = UsageFacts(0, BigDecimal.ZERO, sameOrdersInWindow = 4))))
        assertEquals(Code.ABNORMAL_REPEAT, RiskRules.refusal(facts(used = UsageFacts(0, BigDecimal.ZERO, sameOrdersInWindow = 5))))
        assertEquals(Code.ABNORMAL_REPEAT, RiskRules.refusal(facts(buy.copy(side = Side.SELL), used = UsageFacts(0, BigDecimal.ZERO, 5))))
    }

    @Test
    fun `only virtual environments may order, whatever else is true`() {
        assertNull(RiskRules.refusal(facts()))
        listOf("kr-live", "us-live", "kr-demo", "us-demo", "nope").forEach {
            assertEquals(Code.LIVE_ENV_FORBIDDEN, RiskRules.refusal(facts(buy.copy(environmentId = it))), it)
        }
    }

    @Test
    fun `kill switch, closed market and missing or old quotes refuse in table order`() {
        assertEquals(Code.KILL_SWITCH_ON, RiskRules.refusal(facts(kill = true, open = false)))
        assertEquals(Code.MARKET_CLOSED, RiskRules.refusal(facts(open = false)))
        assertEquals(Code.MARKET_CLOSED, RiskRules.refusal(facts(open = null)))
        assertEquals(Code.QUOTE_UNAVAILABLE, RiskRules.refusal(facts(q = null)))
        assertEquals(Code.QUOTE_UNAVAILABLE, RiskRules.refusal(facts(q = quote.copy(currency = "USD"))))
        assertEquals(Code.QUOTE_STALE, RiskRules.refusal(facts(q = quote.copy(state = "STALE"))))
        assertEquals(Code.QUOTE_STALE, RiskRules.refusal(facts(q = quote.copy(state = "CLOSED"))))
        assertEquals(Code.QUOTE_STALE, RiskRules.refusal(facts(q = quote.copy(verifiedAt = now.minusSeconds(11)))))
        assertEquals(Code.QUOTE_STALE, RiskRules.refusal(facts(q = quote.copy(verifiedAt = null))))
    }

    @Test
    fun `price distance, order size and daily use`() {
        assertEquals(Code.PRICE_TOO_FAR, RiskRules.refusal(facts(buy.copy(price = BigDecimal("73600")))))
        assertNull(RiskRules.refusal(facts(buy.copy(price = BigDecimal("73500")))))
        assertEquals(Code.ORDER_AMOUNT_EXCEEDED, RiskRules.refusal(facts(buy.copy(quantity = BigDecimal("15")))))
        assertEquals(Code.DAILY_COUNT_EXCEEDED, RiskRules.refusal(facts(used = UsageFacts(3, BigDecimal.ZERO))))
        assertEquals(Code.DAILY_AMOUNT_EXCEEDED, RiskRules.refusal(facts(used = UsageFacts(1, BigDecimal("1400001")))))
        // Selling lowers risk: no daily buy amount check.
        assertNull(RiskRules.refusal(facts(buy.copy(side = Side.SELL), used = UsageFacts(1, BigDecimal("1999999")))))
    }

    @Test
    fun `market orders add the buffer and overseas orders need a rate`() {
        val market = buy.copy(orderType = OrderType.MARKET, price = null)
        assertEquals(BigDecimal("735000.0000"), RiskRules.amountKrw(market, BigDecimal("70000"), BigDecimal.ONE, limits))
        val us = OrderFacts("us-virtual", Side.BUY, OrderType.LIMIT, BigDecimal("2"), BigDecimal("100"), "USD")
        val usQuote = QuoteFacts(BigDecimal("100"), "USD", "LIVE", now)
        // US bands (seed V2): under 1 USD by 0.0001, from 1 USD by 0.01.
        val nasd = InstrumentFacts.Known(true, false, listOf(TickStep(BigDecimal.ZERO, BigDecimal.ONE, BigDecimal("0.0001")),
            TickStep(BigDecimal.ONE, null, BigDecimal("0.01"))))
        assertEquals(Code.FX_UNAVAILABLE, RiskRules.refusal(facts(us, q = usQuote, fx = null, instrument = nasd)))
        assertNull(RiskRules.refusal(facts(us, q = usQuote, fx = BigDecimal("1400"), instrument = nasd)))
        assertEquals(Code.TICK_SIZE_INVALID, RiskRules.refusal(facts(us.copy(price = BigDecimal("100.005")), q = usQuote, instrument = nasd)))
        assertEquals(Code.ORDER_AMOUNT_EXCEEDED, RiskRules.refusal(facts(us.copy(quantity = BigDecimal("8")), q = usQuote, fx = BigDecimal("1400"),
            instrument = nasd)))
    }

    @Test
    fun `reservations release and confirm by the 6-8 table, old versions ignored`() {
        val r = LimitReservation("o", "u", "a", LocalDate.of(2026, 12, 9), "ALL", "005930", "BUY", BigDecimal("735000"), BigDecimal("10"), null)
        assertEquals(true, r.accepts(3))
        val partial = r.fill(BigDecimal("4"), BigDecimal("70000"), 3)
        assertEquals(BigDecimal("280000.0000"), partial.filledKrw)
        assertEquals(false, r.accepts(3))
        val done = r.fill(BigDecimal("10"), BigDecimal("70000"), 4)
        assertEquals(BigDecimal("420000.0000"), done.filledKrw)
        assertEquals(0, BigDecimal("35000").compareTo(done.releasedKrw))
        assertEquals("CONFIRMED", r.status)
        val notSent = LimitReservation("p", "u", "a", LocalDate.of(2026, 12, 9), "ALL", "005930", "BUY", BigDecimal("700000"), BigDecimal("10"), null)
        val released = notSent.release(2, uncount = true)
        assertEquals(BigDecimal("700000"), released.releasedKrw)
        assertEquals(true, released.uncount)
        assertEquals("RELEASED", notSent.status)
    }
}
