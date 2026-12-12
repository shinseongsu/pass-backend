package com.pass.account.domain

import com.pass.account.domain.copy.CopyRules
import com.pass.account.domain.copy.LivePrice
import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class CopyRulesTests {
    private val at = Instant.parse("2026-12-09T01:00:00Z")
    private fun holding(symbol: String, qty: String, avg: String) = Holding(symbol, symbol, "KRX", "KRW", BigDecimal(qty), BigDecimal(qty),
        BigDecimal(avg), BigDecimal(avg), BigDecimal(qty) * BigDecimal(avg), BigDecimal(qty) * BigDecimal(avg), BigDecimal.ZERO,
        BigDecimal.ZERO, null, null)
    private val snapshot = AccountSnapshot(InvestEnvironment.KR_VIRTUAL, at,
        AccountSummary(BigDecimal(200000), BigDecimal(200000), BigDecimal.ZERO, BigDecimal(9800000), BigDecimal(10000000)),
        listOf(holding("005930", "2", "70000"), holding("000660", "1", "60000")))

    @Test
    fun `only a newer version replaces an order copy`() {
        assertEquals(true, CopyRules.newer(null, 1))
        assertEquals(true, CopyRules.newer(3, 4))
        assertEquals(false, CopyRules.newer(4, 4))
        assertEquals(false, CopyRules.newer(5, 4))
    }

    @Test
    fun `newer live prices revalue holdings and totals, older ones are ignored, owner-only prices are marked`() {
        assertSame(snapshot, CopyRules.revalue(snapshot, mapOf("005930" to LivePrice(BigDecimal(1), null, at.minusSeconds(1), true))))
        val revalued = CopyRules.revalue(snapshot, mapOf(
            "005930" to LivePrice(BigDecimal(71000), BigDecimal("1.4"), at.plusSeconds(1), false),
            "000660" to LivePrice(BigDecimal(61000), null, at.plusSeconds(1), true)))
        val first = revalued.holdings[0]
        assertEquals(0, first.valuation!!.compareTo(BigDecimal(142000)))
        assertEquals("OWNER_ONLY", first.priceStatus)
        assertNull(revalued.holdings[1].priceStatus)
        assertEquals(0, revalued.summary.valuation!!.compareTo(BigDecimal(203000)))
        assertEquals(0, revalued.summary.totalAssets!!.compareTo(BigDecimal(10003000)))
        assertEquals(0, revalued.summary.cash!!.compareTo(BigDecimal(9800000)))
    }

    @Test
    fun `differences name fields, never values`() {
        val other = snapshot.copy(holdings = listOf(holding("005930", "3", "70000")), summary = snapshot.summary.copy(cash = BigDecimal.ONE))
        assertEquals(listOf("summary.cash", "holding.000660", "holding.005930.quantity"), CopyRules.differences(snapshot, other))
        assertEquals(emptyList(), CopyRules.differences(snapshot, snapshot))
    }
}
