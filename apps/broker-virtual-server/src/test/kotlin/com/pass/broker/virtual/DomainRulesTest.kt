package com.pass.broker.virtual

import com.pass.broker.virtual.domain.CashBalance
import com.pass.broker.virtual.domain.FeeSchedule
import com.pass.broker.virtual.domain.FillRule
import com.pass.broker.virtual.domain.LedgerRefusal
import com.pass.broker.virtual.domain.Position
import com.pass.broker.virtual.domain.PositionKey
import com.pass.broker.virtual.domain.TradePrice
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class DomainRulesTest {
    private val now = Instant.parse("2026-12-09T01:00:10Z")
    private val age = Duration.ofSeconds(10)
    private fun trade(price: String, at: Instant = now) = TradePrice("DOMESTIC", "005930", BigDecimal(price), at, "e")

    @Test
    fun `limit orders fill at the limit price once the trade crosses it (09 8장 4번)`() {
        assertEquals(BigDecimal("70000"), FillRule.price(OrderType.LIMIT, Side.BUY, BigDecimal("70000"), trade("69900"), now, age))
        assertNull(FillRule.price(OrderType.LIMIT, Side.BUY, BigDecimal("70000"), trade("70100"), now, age))
        assertEquals(BigDecimal("70000"), FillRule.price(OrderType.LIMIT, Side.SELL, BigDecimal("70000"), trade("70100"), now, age))
        assertNull(FillRule.price(OrderType.LIMIT, Side.SELL, BigDecimal("70000"), trade("69900"), now, age))
    }

    @Test
    fun `a fresh price that does not cross means the order now waits (G-4)`() {
        val limit = BigDecimal("113000")
        assertEquals(true, FillRule.waits(OrderType.LIMIT, Side.BUY, limit, trade("113500"), now, age))
        assertEquals(false, FillRule.waits(OrderType.LIMIT, Side.BUY, limit, trade("112900"), now, age))
        assertEquals(true, FillRule.waits(OrderType.LIMIT, Side.SELL, limit, trade("112900"), now, age))
        assertEquals(false, FillRule.waits(OrderType.MARKET, Side.BUY, null, trade("113500"), now, age))
    }

    @Test
    fun `a limit order that crossed on arrival fills at the opposite price, never worse than its limit (P-03)`() {
        val buy = BigDecimal("115000")
        // No order book: the trade price (current price), not the limit.
        assertEquals(BigDecimal("113700"), FillRule.price(OrderType.LIMIT, Side.BUY, buy, trade("113700"), now, age, marketableOnEntry = true))
        // Ask 1 known: that price; above the limit it is capped at the limit.
        assertEquals(BigDecimal("113800"), FillRule.price(OrderType.LIMIT, Side.BUY, buy, trade("113700"), now, age, true, BigDecimal("113800")))
        assertEquals(buy, FillRule.price(OrderType.LIMIT, Side.BUY, buy, trade("113700"), now, age, true, BigDecimal("116000")))
        // Sell: bid 1 or the trade price, never below the limit.
        val sell = BigDecimal("110000")
        assertEquals(BigDecimal("113700"), FillRule.price(OrderType.LIMIT, Side.SELL, sell, trade("113700"), now, age, marketableOnEntry = true))
        assertEquals(sell, FillRule.price(OrderType.LIMIT, Side.SELL, sell, trade("113700"), now, age, true, BigDecimal("109000")))
        // A resting order still fills at its own limit.
        assertEquals(buy, FillRule.price(OrderType.LIMIT, Side.BUY, buy, trade("113700"), now, age, marketableOnEntry = false))
        // Not crossing: no fill either way.
        assertNull(FillRule.price(OrderType.LIMIT, Side.BUY, buy, trade("115100"), now, age, marketableOnEntry = true))
    }

    @Test
    fun `market orders take the trade price, and a price older than 10 seconds never fills`() {
        assertEquals(BigDecimal("70100"), FillRule.price(OrderType.MARKET, Side.BUY, null, trade("70100"), now, age))
        assertNull(FillRule.price(OrderType.MARKET, Side.BUY, null, trade("70100", now.minusSeconds(11)), now, age))
        assertNull(FillRule.price(OrderType.MARKET, Side.SELL, null, trade("0"), now, age))
    }

    @Test
    fun `fees and tax come from settings and round down, holds round up`() {
        val fees = FeeSchedule(BigDecimal("0.00015"), BigDecimal("0.002"))
        assertEquals(BigDecimal("105"), fees.fee(BigDecimal("700000"), "KRW"))
        assertEquals(BigDecimal("1400"), fees.tax(Side.SELL, BigDecimal("700000"), "KRW"))
        assertEquals(BigDecimal("0"), fees.tax(Side.BUY, BigDecimal("700000"), "KRW"))
        // 70000 × 10 × 1.05 = 735000, + commission 110.25 → 111 (up)
        assertEquals(BigDecimal("735111"), fees.buyHold(BigDecimal("70000"), BigDecimal("10"), BigDecimal("0.05"), "KRW"))
        // 1.0001 × 10 = 10.001 → 10.01 (up), commission 0.01001 → 0.02 (up)
        assertEquals(BigDecimal("10.03"), FeeSchedule(BigDecimal("0.001"), BigDecimal.ZERO).buyHold(BigDecimal("1.0001"), BigDecimal("10"), BigDecimal.ZERO, "USD"))
    }

    @Test
    fun `cash and shares never go below what is held`() {
        val cash = CashBalance("a", BigDecimal("1000"))
        cash.reserve(BigDecimal("600"))
        assertEquals("INSUFFICIENT_CASH", assertFailsWith<LedgerRefusal> { cash.reserve(BigDecimal("401")) }.code)
        assertFailsWith<LedgerRefusal> { cash.pay(BigDecimal("401")) }
        cash.release(BigDecimal("600"))
        cash.pay(BigDecimal("1000"))
        assertEquals(BigDecimal.ZERO, cash.available.stripTrailingZeros())
        val position = Position(PositionKey("a", "005930"), "KRX")
        position.bought(BigDecimal("10"), BigDecimal("70000"))
        position.bought(BigDecimal("10"), BigDecimal("72000"))
        assertEquals(BigDecimal("71000.0000"), position.averagePrice)
        position.reserve(BigDecimal("15"))
        assertEquals("INSUFFICIENT_QUANTITY", assertFailsWith<LedgerRefusal> { position.reserve(BigDecimal("6")) }.code)
        position.sold(BigDecimal("15"))
        assertEquals(BigDecimal("5"), position.quantity)
    }
}
