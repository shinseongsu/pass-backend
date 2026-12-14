package com.pass.contracts.event

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** corporate-action-server's topics (07 D8). This file is the owner of their payloads. */
object CorporateActionTopics {
    const val SCHEDULE = "corporate-action.schedule"
}

object CorporateActionEventTypes {
    const val SCHEDULE = "corporate-action.schedule"
}

/**
 * What happened to one action ([phase]): `ANNOUNCED` (first seen), `UPDATED` (values or confirmation changed), `HELD`
 * (an operator stopped it), `CANCELED` (the filing was withdrawn), `EX_DATE` (entitlement fixed or split applied to the
 * virtual accounts), `PAID` (dividend paid into them). Market information only: no account, user or holding in it, and
 * `environment` is null (`_공통규칙.md` 3장). `aggregateId` = [actionId], `aggregateVersion` = the action's version.
 * Factors: `priceFactor = ratio.from / ratio.to` multiplies prices before [exDate]; `qtyFactor` = the inverse.
 */
data class CorporateActionSchedulePayload(
    val actionId: String,
    val phase: String,
    val market: String,
    val symbol: String,
    val actionType: String,
    val recordDate: LocalDate?,
    val exDate: LocalDate?,
    val exDateSource: String?,
    val effectiveDate: LocalDate?,
    val payDate: LocalDate?,
    val ratio: Ratio?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val priceFactor: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val qtyFactor: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val cashPerShare: BigDecimal?,
    val currency: String?,
    val priceJumpExpected: Boolean,
    val confirmed: Boolean,
    val status: String,
    val source: String,
    val sourceApiId: String,
    val changedAt: Instant,
) {
    data class Ratio(
        @get:JsonFormat(shape = JsonFormat.Shape.STRING) val from: BigDecimal,
        @get:JsonFormat(shape = JsonFormat.Shape.STRING) val to: BigDecimal,
    )
}
