package com.pass.account.domain

import java.math.BigDecimal
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AccountSummaryTests {
    private fun holding(purchase: String?, valuation: String?, profit: String?) = Holding(
        symbol = "TEST", name = "테스트", exchange = "NASD", currency = "USD",
        quantity = BigDecimal.ONE, availableQuantity = BigDecimal.ONE,
        averagePrice = null, currentPrice = null,
        purchaseAmount = purchase?.toBigDecimal(), valuation = valuation?.toBigDecimal(),
        profit = profit?.toBigDecimal(), profitRate = null, priceChangeRate = null,
    )

    @Test
    fun `amounts keep decimal precision and rate uses total purchase rather than average rates`() {
        val summary = AccountSummary.fromHoldings(listOf(
            holding("0.1", "0.2", "0.1"), holding("0.3", "0.4", "0.1"),
        ))
        assertEquals("0.6", summary.valuation?.toPlainString())
        assertEquals("0.4", summary.purchaseAmount?.toPlainString())
        assertEquals("0.2", summary.profit?.toPlainString())
        assertEquals("50.0000", summary.profitRate?.toPlainString())
        assertNull(summary.cash)
        assertNull(summary.totalAssets)
    }

    @Test
    fun `missing amounts remain unknown instead of becoming an incomplete total`() {
        val summary = AccountSummary.fromHoldings(listOf(
            holding("3", "4", "1"), holding(null, "2", null),
        ))
        assertEquals("6", summary.valuation?.toPlainString())
        assertNull(summary.purchaseAmount)
        assertNull(summary.profit)
        assertNull(summary.profitRate)
    }

    @Test
    fun `empty holdings have zero stock totals and no invented cash or rate`() {
        val summary = AccountSummary.fromHoldings(emptyList())
        assertEquals(BigDecimal.ZERO, summary.valuation)
        assertEquals(BigDecimal.ZERO, summary.purchaseAmount)
        assertEquals(BigDecimal.ZERO, summary.profit)
        assertNull(summary.profitRate)
        assertNull(summary.cash)
        assertNull(summary.totalAssets)
    }

    @Test
    fun `rate rounds to four places and is absent for nonpositive purchase`() {
        assertEquals("-33.3333", AccountSummary(null, "3".toBigDecimal(), "-1".toBigDecimal(), null, null).profitRate?.toPlainString())
        for (purchase in listOf("0", "-1")) {
            assertNull(AccountSummary(null, purchase.toBigDecimal(), BigDecimal.ONE, null, null).profitRate)
        }
    }
}
