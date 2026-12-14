package com.pass.corporateaction.domain

import com.pass.core.Market
import java.math.BigDecimal
import java.time.LocalDate

/** What a filing says, before it is stored (07 D4). Null = the filing did not say (or the text could not be read). */
data class ActionDraft(
    val market: Market,
    val symbol: String,
    val actionType: ActionType,
    val source: String,
    val sourceApiId: String,
    val sourceDocKey: String?,
    val title: String?,
    val recordDate: LocalDate?,
    val exDate: LocalDate?,
    val effectiveDate: LocalDate?,
    val payDate: LocalDate?,
    val tradingHalt: String?,
    val ratioFrom: BigDecimal?,
    val ratioTo: BigDecimal?,
    val cashPerShare: BigDecimal?,
    val currency: String,
) {
    /** Unique within the source: one action per symbol, kind and date, so a correction (정정 공시) updates the same row. */
    val sourceKey: String get() = "$symbol:$actionType:${recordDate ?: effectiveDate ?: sourceDocKey}".take(128)
}

/** The ex-date and where it came from: SOURCE (the filing said), CALCULATED (trading calendar), CALCULATED_WEEKDAYS. */
data class ExDate(val date: LocalDate, val source: String)
