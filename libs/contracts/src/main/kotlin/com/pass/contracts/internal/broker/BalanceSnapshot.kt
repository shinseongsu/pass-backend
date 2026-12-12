package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonInclude
import com.pass.core.Broker
import com.pass.core.Currency
import java.math.BigDecimal
import java.time.Instant

// GET /internal/v1/broker/accounts/{accountId}/balance?environment= (06-증권사-연결.md 6-5). Amounts are JSON strings.
data class BalanceSnapshot(
    val environment: String,
    val broker: Broker,
    val asOf: Instant,
    val currency: Currency,
    val summary: BalanceSummary,
    val holdings: List<BalanceHolding>,
)

data class BalanceSummary(
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val valuation: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val purchaseAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val profit: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val cash: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val totalAssets: BigDecimal?,
)

data class BalanceHolding(
    val symbol: String,
    val name: String,
    val exchange: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val availableQuantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val averagePrice: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val currentPrice: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val purchaseAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val valuation: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val profit: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val profitRate: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val priceChangeRate: BigDecimal?,
    /**
     * Price note (optional, broker-virtual only): `NO_QUOTE` (no recent trade price, [currentPrice] empty) or `OWNER_ONLY`
     * (the price comes from a source other users may not see; shown because a balance is answered to its owner only —
     * 사용자 결정 2026-12-09, 아키텍처 점검 D-1). Absent = a SHARED price.
     */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val priceStatus: String? = null,
)
