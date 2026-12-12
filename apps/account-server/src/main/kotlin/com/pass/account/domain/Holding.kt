package com.pass.account.domain

import java.math.BigDecimal

data class Holding(
    val symbol: String,
    val name: String,
    val exchange: String,
    val currency: String,
    val quantity: BigDecimal,
    val availableQuantity: BigDecimal,
    val averagePrice: BigDecimal?,
    val currentPrice: BigDecimal?,
    val purchaseAmount: BigDecimal?,
    val valuation: BigDecimal?,
    val profit: BigDecimal?,
    val profitRate: BigDecimal?,
    val priceChangeRate: BigDecimal?,
    /** Price note (virtual accounts only): NO_QUOTE (no price) or OWNER_ONLY (owner-only source, shown to the owner, D-1). */
    val priceStatus: String? = null,
)
