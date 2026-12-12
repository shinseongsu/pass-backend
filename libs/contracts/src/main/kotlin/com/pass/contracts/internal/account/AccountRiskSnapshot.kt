package com.pass.contracts.internal.account

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant

/**
 * `GET /internal/v1/accounts/{accountId}/risk-snapshot` (03 6.3, 05 6-7 11·12번): one virtual account's money as the
 * order checks need it, from account-server's copy. The owner is the signed `X-Pass-User-Id`; another user's account is
 * 404 `ACCOUNT_NOT_FOUND`, a copy not built yet is 503 `ACCOUNT_NOT_READY`. No account numbers. Amounts are strings in
 * the account's [currency] (callers convert to KRW themselves).
 *
 * - [asOf]: when account answered. [snapshotAt]: broker-virtual's balance time the copy holds. [stale]: the copy could not
 *   follow broker-virtual (last pull failed) — callers treat it as "no snapshot".
 * - [totalAssets]: cash (held cash included) + holdings. A holding without a live price counts at purchase cost and sets
 *   [estimated].
 * - [dailyPnl] = [totalAssets] − [dailyPnlBase]. [dailyPnlBasis]: `PREVIOUS_CLOSE` (the last end-of-day copy before
 *   today, 03 9.3), `LAST_BEFORE_TODAY` (the last balance copied before today began), `FIRST_SNAPSHOT` (the account's
 *   first copy, an account opened today).
 */
data class AccountRiskSnapshot(
    val accountId: String,
    val market: String,
    val environment: String,
    val currency: String,
    val asOf: Instant,
    val snapshotAt: Instant?,
    val stale: Boolean,
    val estimated: Boolean,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val cash: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val totalAssets: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val dailyPnl: BigDecimal?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val dailyPnlBase: BigDecimal?,
    val dailyPnlBasis: String?,
    val positions: List<RiskPosition>,
)

/** One holding: [value] is quantity × live price, or the purchase cost when no allowed price is known ([estimated]). */
data class RiskPosition(
    val exchange: String,
    val symbol: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val value: BigDecimal,
    val estimated: Boolean,
)

object DailyPnlBasis {
    const val PREVIOUS_CLOSE = "PREVIOUS_CLOSE"
    const val LAST_BEFORE_TODAY = "LAST_BEFORE_TODAY"
    const val FIRST_SNAPSHOT = "FIRST_SNAPSHOT"
}
