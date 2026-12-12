package com.pass.contracts.internal.broker

import com.pass.core.Market

/**
 * `GET /internal/v1/broker/accounts/terms` (09 6.2, 14장): the numbers behind virtual accounts, so the screen can label
 * undecided ones "임시값" ([provisional]). account-server passes it on as `terms` of `GET /api/v1/accounts` unchanged
 * (아키텍처 D-7 ④). Amounts and rates are plain strings (`toPlainString`, 0.00015 = 0.015%).
 */
data class VirtualAccountTerms(
    val provisional: Boolean,
    val openingCash: Map<Market, String>,
    val fees: Map<Market, Fees>,
    /** IMMEDIATE = cash moves at the fill (09 14장 제안). */
    val settlement: String,
    val marketOrderBufferRate: String,
    /** 19-d: the smallest order per market in the account currency (CRYPTO "5000", Upbit KRW market). Absent = none. */
    val minOrderAmount: Map<Market, String> = emptyMap(),
    /**
     * B5: rates per market and instrument type (`DOMESTIC.ETF` has no sell tax). [fees] stays the market's default type
     * (STOCK, coins CRYPTO) for older readers. Absent = every type pays [fees].
     */
    val feesByType: Map<Market, Map<String, Fees>> = emptyMap(),
) {
    data class Fees(val commissionRate: String, val sellTaxRate: String)
}
