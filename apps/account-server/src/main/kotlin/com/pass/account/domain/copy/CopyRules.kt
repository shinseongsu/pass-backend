package com.pass.account.domain.copy

import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.AccountSummary
import com.pass.account.domain.Holding
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/** Where screen reads come from (03 13장 9단계: 이중 조회 비교 뒤 전환). */
enum class ReadMode {
    /** broker-virtual answers, as before 9단계. */
    DIRECT,

    /** broker-virtual answers; the copy is read too and differences are logged (`account.compare`). */
    COMPARE,

    /** The copy answers. */
    COPY,
}

/**
 * A live price the owner may see on their own account (04 2-1 `OWNER_ONLY` 뜻 ③): already filtered by source
 * (`OwnAccountQuoteUse`), `state=LIVE` only. [shared] = `visibility=SHARED`.
 */
data class LivePrice(val price: BigDecimal, val changeRate: BigDecimal?, val tradedAt: Instant, val shared: Boolean)

object CopyRules {
    /** An event replaces an order copy only when it is newer (03 7.2 버전 비교). */
    fun newer(stored: Long?, incoming: Long): Boolean = stored == null || incoming > stored

    /**
     * Holdings revalued with live prices newer than the snapshot. A symbol without an allowed live price keeps the
     * snapshot's value and note. Totals are recomputed only when every holding has a value; cash comes from the snapshot.
     */
    fun revalue(snapshot: AccountSnapshot, prices: Map<String, LivePrice>): AccountSnapshot {
        val holdings = snapshot.holdings.map { holding ->
            val live = prices[holding.symbol]?.takeIf { it.tradedAt.isAfter(snapshot.updatedAt) } ?: return@map holding
            val valuation = live.price * holding.quantity
            val profit = holding.purchaseAmount?.let { valuation - it }
            holding.copy(currentPrice = live.price, valuation = valuation, profit = profit,
                profitRate = profit?.let { rate(it, holding.purchaseAmount) }, priceChangeRate = live.changeRate,
                priceStatus = if (live.shared) null else "OWNER_ONLY")
        }
        if (holdings == snapshot.holdings) return snapshot
        val summary = snapshot.summary
        val cashTotal = summary.totalAssets?.let { total -> summary.valuation?.let { total - it } }
        val valuation = if (holdings.all { it.valuation != null }) holdings.sumOf { it.valuation!! } else null
        return snapshot.copy(holdings = holdings, summary = AccountSummary(valuation, summary.purchaseAmount,
            valuation?.let { v -> summary.purchaseAmount?.let { v - it } }, summary.cash, valuation?.let { v -> cashTotal?.plus(v) }))
    }

    /** Differences between two answers for the same account (COMPARE): field names only, never values. */
    fun differences(direct: AccountSnapshot, copy: AccountSnapshot): List<String> {
        val out = mutableListOf<String>()
        if (!same(direct.summary.cash, copy.summary.cash)) out += "summary.cash"
        if (!same(direct.summary.purchaseAmount, copy.summary.purchaseAmount)) out += "summary.purchaseAmount"
        val left = direct.holdings.associateBy(Holding::symbol)
        val right = copy.holdings.associateBy(Holding::symbol)
        (left.keys + right.keys).sorted().forEach { symbol ->
            val a = left[symbol]
            val b = right[symbol]
            when {
                a == null || b == null -> out += "holding.$symbol"
                !same(a.quantity, b.quantity) -> out += "holding.$symbol.quantity"
                !same(a.averagePrice, b.averagePrice) -> out += "holding.$symbol.averagePrice"
            }
        }
        return out
    }

    private fun same(a: BigDecimal?, b: BigDecimal?) = if (a == null || b == null) a == b else a.compareTo(b) == 0

    private fun rate(profit: BigDecimal, purchase: BigDecimal?): BigDecimal? =
        if (purchase == null || purchase.signum() == 0) null else profit.multiply(BigDecimal(100)).divide(purchase, 2, RoundingMode.HALF_UP)
}
