package com.pass.broker.fake.domain

import java.math.BigDecimal
import java.math.RoundingMode

// One fake paper account per environment. Values are broker-neutral; the KIS face maps them to KIS fields.
data class FakeAccount(val cash: BigDecimal?, val holdings: List<FakeHolding>)

data class FakeHolding(
    val symbol: String,
    val name: String,
    val exchange: String,
    val quantity: BigDecimal,
    val availableQuantity: BigDecimal,
    val averagePrice: BigDecimal,
    val currentPrice: BigDecimal,
    val priceChangeRate: BigDecimal? = null,
) {
    val purchaseAmount: BigDecimal get() = quantity.multiply(averagePrice)
    val valuation: BigDecimal get() = quantity.multiply(currentPrice)
    val profit: BigDecimal get() = valuation.subtract(purchaseAmount)
    val profitRate: BigDecimal
        get() = if (purchaseAmount.signum() == 0) BigDecimal.ZERO
        else profit.multiply(BigDecimal(100)).divide(purchaseAmount, 2, RoundingMode.HALF_UP)
}
