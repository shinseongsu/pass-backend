package com.pass.account.domain.daily

import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.copy.LedgerCopy
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate

/** One holding as it stood at the close (03 4.1 `daily_account_snapshot.holdings`). */
data class DailyHolding(
    val exchange: String,
    val symbol: String,
    val quantity: BigDecimal,
    val averagePrice: BigDecimal?,
    val closePrice: BigDecimal?,
    val valuation: BigDecimal?,
    val unrealizedPnl: BigDecimal?,
)

/**
 * 장 마감 확정 사본 (03 9.3): one row per account and trade date, added once and never changed. A later correction is a
 * new [revision]. Amounts are in [currency]; [fxRate] (KRW per unit) only for non-KRW accounts.
 */
data class DailySnapshot(
    val userId: String,
    val accountId: String,
    val tradeDate: LocalDate,
    val revision: Int,
    val market: String,
    val environment: String,
    val currency: String,
    val asOf: Instant,
    val cash: BigDecimal?,
    val purchaseAmount: BigDecimal?,
    val valuation: BigDecimal?,
    val totalAssets: BigDecimal?,
    val realizedPnl: BigDecimal?,
    val realizedPnlEstimated: Boolean,
    val unrealizedPnl: BigDecimal?,
    val fxRate: BigDecimal?,
    val holdings: List<DailyHolding>,
)

object DailyRules {
    /**
     * The close of [tradeDate] from the copy just reconciled with broker-virtual. broker-virtual reports no realized
     * profit, so it is derived when yesterday's close is known: (today's total − yesterday's total) − (today's unrealized −
     * yesterday's unrealized). Virtual accounts have no deposits or withdrawals, so what changed the total and is not
     * unrealized was realized (fees included) — marked estimated. Without yesterday's close it stays null (not guessed).
     */
    fun close(ledger: LedgerCopy, tradeDate: LocalDate, balance: AccountSnapshot, previous: DailySnapshot?, fxRate: BigDecimal?): DailySnapshot {
        val s = balance.summary
        val realized = previous?.let { p ->
            val total = s.totalAssets ?: return@let null
            val pTotal = p.totalAssets ?: return@let null
            val unrealized = s.profit ?: return@let null
            val pUnrealized = p.unrealizedPnl ?: return@let null
            (total - pTotal) - (unrealized - pUnrealized)
        }
        return DailySnapshot(ledger.userId, ledger.accountId, tradeDate, 1, ledger.market, ledger.environment, ledger.currency,
            balance.updatedAt, s.cash, s.purchaseAmount, s.valuation, s.totalAssets, realized, realized != null, s.profit,
            fxRate.takeIf { ledger.currency != "KRW" },
            balance.holdings.map { DailyHolding(it.exchange, it.symbol, it.quantity, it.averagePrice, it.currentPrice, it.valuation, it.profit) })
    }
}
