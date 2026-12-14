package com.pass.strategy

import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.strategy.domain.RuleCondition
import com.pass.strategy.domain.RuleGate
import com.pass.strategy.domain.Size
import com.pass.strategy.domain.StrategyParams
import com.pass.strategy.domain.RegularBuySchedule
import com.pass.strategy.domain.backtest.BacktestBar
import com.pass.strategy.domain.backtest.BacktestBook
import com.pass.strategy.domain.backtest.BacktestEngine
import com.pass.strategy.domain.backtest.BacktestTerms
import com.pass.strategy.domain.backtest.BarSize
import com.pass.strategy.domain.backtest.OrderStatus
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 07 A15: numbers checked by hand with the virtual account rules (B3·B5, 코인 C-2·C-5). */
class BacktestEngineTests {
    private val kr = BacktestTerms(BigDecimal("10000000"), BigDecimal("0.000140527"), BigDecimal("0.002"), BigDecimal("0.05"), null)
    private val coin = BacktestTerms(BigDecimal("10000000"), BigDecimal("0.0005"), BigDecimal.ZERO, BigDecimal("0.05"), BigDecimal("5000"))
    private val monday = LocalDate.of(2026, 12, 7)

    private fun bar(day: Int, open: Int, high: Int, low: Int, close: Int) = monday.plusDays(day.toLong()).let {
        BacktestBar(it.atStartOfDay().toInstant(ZoneOffset.UTC), it, BigDecimal(open), BigDecimal(high), BigDecimal(low), BigDecimal(close))
    }

    private fun n(text: String) = BigDecimal(text)

    @Test
    fun `regular buy - whole shares at the open, fees cut to won, return and drawdown`() {
        val params = StrategyParams.RegularBuy(n("1000000"), RegularBuySchedule.Daily)
        val out = BacktestEngine(Market.DOMESTIC, BarSize.DAY, kr).run(params, listOf(bar(0, 70000, 70500, 68500, 69000), bar(1, 71000, 72500, 70800, 72000)), 0)
        // 14주 × 70,000 = 980,000, 수수료 137.71646 → 137 / 14주 × 71,000 = 994,000, 수수료 139.683838 → 139
        assertEquals(listOf("980000" to "137", "994000" to "139"), out.orders.map { it.amount!!.toPlainString() to it.fee!!.toPlainString() })
        assertEquals(n("8025724"), out.cash)
        assertEquals(n("10041724"), out.finalValue)            // 8,025,724 + 28 × 72,000
        assertEquals(n("0.42"), out.returnRate)                // 41,724 ÷ 10,000,000 = 0.41724%
        assertEquals(n("0.14"), out.maxDrawdownRate)           // 첫날 9,985,863: 14,137 ÷ 10,000,000
        assertEquals(listOf(n("9985863"), n("10041724")), out.equity.map { it.value })
        assertEquals(n("276"), out.totalFee)
    }

    @Test
    fun `book - sell pays fee and 0_20 percent tax, buys beyond cash with the 5 percent buffer are refused`() {
        val book = BacktestBook(Market.DOMESTIC, kr)
        val at = Instant.EPOCH
        book.trade(at, Side.BUY, "T", n("70000"), n("10"), marketOrder = true)
        val sell = book.trade(at, Side.SELL, "T", n("71000"), n("10"), marketOrder = true)
        assertEquals(listOf(n("710000"), n("99"), n("1420")), listOf(sell.amount, sell.fee, sell.tax))
        assertEquals(n("10008383"), book.cash)                 // 10,000,000 − 700,000 − 98 + 710,000 − 99 − 1,420
        assertEquals("INSUFFICIENT_CASH", book.trade(at, Side.BUY, "T", n("50000"), n("200"), marketOrder = true).code)
        assertEquals("INSUFFICIENT_QUANTITY", book.trade(at, Side.SELL, "T", n("50000"), n("1"), marketOrder = true).code)
    }

    @Test
    fun `coin amount buy - 8 decimals like the virtual account, and the 5,000 won floor`() {
        val book = BacktestBook(Market.CRYPTO, coin)
        val order = book.buyAmount(Instant.EPOCH, "T", n("64447000"), n("10000"))
        assertEquals(listOf(n("0.00015516"), n("9999.59652000"), n("4.99979826")), listOf(order.quantity, order.amount, order.fee))
        assertEquals("ORDER_AMOUNT_TOO_SMALL", book.buyAmount(Instant.EPOCH, "T", n("64447000"), n("4000")).code)
    }

    @Test
    fun `rule - orders at the next open on an edge only, warm-up bars never order`() {
        val rule = StrategyParams.Rule(listOf(RuleCondition.PriceLevel(true, n("100"))), Side.BUY, Size(n("10"), null), 5)
        val bars = listOf(bar(0, 90, 90, 90, 101), bar(1, 95, 96, 94, 95), bar(2, 99, 106, 98, 105), bar(3, 108, 111, 107, 110),
            bar(4, 100, 100, 89, 90), bar(5, 110, 121, 109, 120))
        val out = BacktestEngine(Market.DOMESTIC, BarSize.DAY, kr).run(rule, bars, 1)
        assertEquals(listOf(OrderStatus.FILLED to n("108"), OrderStatus.SKIPPED to null), out.orders.map { it.status to it.price })
        assertEquals("NO_NEXT_BAR", out.orders.last().code)
        assertEquals(bars[3].openAt, out.orders.first().at)
        assertEquals(5, out.bars)
    }

    @Test
    fun `price condition - a gap fills at the open, a resting limit is cancelled at the day's end for stocks and fills for coins`() {
        fun cond(type: OrderType, price: String?) = StrategyParams.PriceCondition(false, n("100"), Side.BUY, type, price?.let(::n), Size(n("1"), null), null)
        val gap = BacktestEngine(Market.DOMESTIC, BarSize.DAY, kr).run(cond(OrderType.MARKET, null), listOf(bar(0, 97, 99, 96, 98)), 0)
        assertEquals(n("97"), gap.orders.single().price)
        val bars = listOf(bar(0, 105, 106, 99, 101), bar(1, 99, 100, 97, 98))
        val stock = BacktestEngine(Market.DOMESTIC, BarSize.DAY, kr).run(cond(OrderType.LIMIT, "98"), bars, 0)
        assertEquals(OrderStatus.CANCELLED to "END_OF_DAY", stock.orders.single().let { it.status to it.code })
        val coinTerms = coin.copy(minOrderAmount = null)
        val crypto = BacktestEngine(Market.CRYPTO, BarSize.DAY, coinTerms).run(cond(OrderType.LIMIT, "98"), bars, 0)
        assertEquals(OrderStatus.FILLED to n("98"), crypto.orders.single().let { it.status to it.price })
    }

    @Test
    fun `the rule gate fires on an edge, and the cooldown uses the edge up`() {
        val gate = RuleGate()
        val t = Instant.parse("2026-12-14T00:00:00Z")
        assertFalse(gate.fire(true, t, 5))                    // the first judgement is never an edge
        assertFalse(gate.fire(false, t, 5))
        assertTrue(gate.fire(true, t.plusSeconds(60), 5))
        assertFalse(gate.fire(false, t.plusSeconds(120), 5))
        assertFalse(gate.fire(true, t.plusSeconds(180), 5))    // 2 minutes after the order: still resting
        assertFalse(gate.fire(true, t.plusSeconds(900), 5))    // still holding: no new edge
    }
}
