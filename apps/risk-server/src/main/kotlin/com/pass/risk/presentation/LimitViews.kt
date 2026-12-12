package com.pass.risk.presentation

import com.pass.risk.domain.RiskLimits

/** Limits as the screen shows them: decimal strings under the 05 6-7 key names. */
object LimitViews {
    fun of(limits: RiskLimits): Map<String, Any> = linkedMapOf(
        "maxOrderAmountKrw" to limits.maxOrderAmountKrw.toPlainString(),
        "maxOrderQty" to limits.maxOrderQty.toPlainString(),
        "maxDailyOrderCount" to limits.maxDailyOrderCount,
        "maxDailyBuyAmountKrw" to limits.maxDailyBuyAmountKrw.toPlainString(),
        "maxPriceDeviationPct" to limits.maxPriceDeviationPct.toPlainString(),
        "quoteMaxAgeSeconds" to limits.quoteMaxAgeSeconds,
        "marketOrderBufferPct" to limits.marketOrderBufferPct.toPlainString(),
        "abnormalRepeatCount" to limits.abnormalRepeatCount,
        "abnormalRepeatWindowSeconds" to limits.abnormalRepeatWindowSeconds,
        "maxDailyLossKrw" to limits.maxDailyLossKrw.toPlainString(),
        "maxPositionWeightPct" to limits.maxPositionWeightPct.toPlainString(),
    )
}
