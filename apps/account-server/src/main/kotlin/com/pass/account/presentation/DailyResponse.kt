package com.pass.account.presentation

import com.pass.account.domain.daily.DailySnapshot
import java.math.BigDecimal

/** One close for the screen (03 6.1 `daily`). Amounts are plain strings or null (never guessed). */
data class DailyResponse(
    val tradeDate: String,
    val market: String,
    val currency: String,
    val revision: Int,
    val cash: String?,
    val purchaseAmount: String?,
    val valuation: String?,
    val totalAssets: String?,
    val realizedPnl: String?,
    val realizedPnlEstimated: Boolean,
    val unrealizedPnl: String?,
    val fxRate: String?,
    val holdings: List<Map<String, String?>>,
) {
    companion object {
        fun from(d: DailySnapshot) = DailyResponse(d.tradeDate.toString(), d.market, d.currency, d.revision, d.cash.plain(),
            d.purchaseAmount.plain(), d.valuation.plain(), d.totalAssets.plain(), d.realizedPnl.plain(), d.realizedPnlEstimated,
            d.unrealizedPnl.plain(), d.fxRate.plain(),
            d.holdings.map {
                mapOf("exchange" to it.exchange, "symbol" to it.symbol, "quantity" to it.quantity.plain(), "averagePrice" to it.averagePrice.plain(),
                    "closePrice" to it.closePrice.plain(), "valuation" to it.valuation.plain(), "unrealizedPnl" to it.unrealizedPnl.plain())
            })

        private fun BigDecimal?.plain(): String? = this?.stripTrailingZeros()?.toPlainString()
    }
}
