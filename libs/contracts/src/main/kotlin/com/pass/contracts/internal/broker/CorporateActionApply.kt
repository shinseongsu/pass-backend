package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonFormat
import com.pass.core.Market
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/**
 * corporate-action → broker-virtual (아키텍처 F-11, 09 4.2-2, 6.2): put one action into every virtual account it reaches.
 * Idempotent per (actionId, accountId): sending the same step again changes nothing and counts the account as [CorporateActionApplyResult.already].
 *
 * - `ENTITLE` (cash dividend, from the ex-date): accounts that held [symbol] just before [cutoff] (the ex-date's start in the
 *   market's time zone) are entitled; gross, tax and net are fixed now, no money moves yet.
 * - `PAY` (on the pay date): every entitled account gets the net amount (ledger `DIVIDEND` + `TAX`).
 * - `ADJUST` (split or reverse split, on the first day trading at the new price): quantity × [ratioTo] / [ratioFrom], the part
 *   under one share paid in cash, average price × [ratioFrom] / [ratioTo] (ledger `SPLIT_ADJUST`). Open orders of the symbol
 *   in that account are canceled first (`CORPORATE_ACTION`).
 */
data class CorporateActionApplyRequest(
    val actionId: String,
    val step: String,
    val market: Market,
    val symbol: String,
    val actionType: String,
    val cutoff: Instant? = null,
    val payDate: LocalDate? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val cashPerShare: BigDecimal? = null,
    val currency: String? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val ratioFrom: BigDecimal? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val ratioTo: BigDecimal? = null,
) {
    companion object Steps {
        const val ENTITLE = "ENTITLE"
        const val PAY = "PAY"
        const val ADJUST = "ADJUST"
    }
}

/** [accounts] reached; [applied] changed now, [already] done before (same action and account), [skipped] closed accounts. */
data class CorporateActionApplyResult(
    val actionId: String,
    val step: String,
    val accounts: Int,
    val applied: Int,
    val already: Int,
    val skipped: Int,
)

/** Symbols held in open virtual accounts of one market: what corporate-action collects filings for. No user or amount. */
data class HeldSymbolsResponse(val market: Market, val symbols: List<String>)

/** One line of "배당·분할" in an account's history (09 4.2-2), owner only. Amounts are strings; null = not this kind. */
data class AccountCorporateActionView(
    val actionId: String,
    val actionType: String,
    val status: String,
    val symbol: String,
    val exchange: String?,
    val currency: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantityBefore: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantityAfter: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val cashPerShare: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val grossAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val taxAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val netAmount: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val fractionCash: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val averagePriceAfter: BigDecimal?,
    val payDate: LocalDate?,
    val createdAt: Instant,
    val paidAt: Instant?,
)

data class AccountCorporateActionsResponse(val entries: List<AccountCorporateActionView>)
