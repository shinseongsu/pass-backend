package com.pass.account.domain

import java.math.BigDecimal
import java.math.RoundingMode

data class AccountSummary(
    val valuation: BigDecimal?,
    val purchaseAmount: BigDecimal?,
    val profit: BigDecimal?,
    val cash: BigDecimal?,
    val totalAssets: BigDecimal?,
) {
    val profitRate: BigDecimal?
        get() = if (purchaseAmount != null && profit != null && purchaseAmount > BigDecimal.ZERO) {
            profit.multiply(BigDecimal(100)).divide(purchaseAmount, 4, RoundingMode.HALF_UP)
        } else null

    companion object {
        fun fromHoldings(holdings: List<Holding>): AccountSummary = AccountSummary(
            valuation = sum(holdings.map { it.valuation }),
            purchaseAmount = sum(holdings.map { it.purchaseAmount }),
            profit = sum(holdings.map { it.profit }),
            cash = null,
            totalAssets = null,
        )

        private fun sum(values: List<BigDecimal?>): BigDecimal? =
            if (values.any { it == null }) null else values.fold(BigDecimal.ZERO) { sum, value -> sum + value!! }
    }
}
