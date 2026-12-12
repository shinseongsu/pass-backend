package com.pass.account.domain.daily

import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.copy.CopyStatus
import com.pass.account.domain.copy.LedgerCopy
import com.pass.contracts.internal.account.AccountRiskSnapshot
import com.pass.contracts.internal.account.RiskPosition
import java.math.BigDecimal
import java.time.Instant

/** The total assets a day's profit and loss is measured from, and which copy it came from (`DailyPnlBasis`). */
data class PnlBase(val totalAssets: BigDecimal, val basis: String)

/**
 * risk-snapshot (03 6.3, 05 6-7 11·12번) from the owner's revalued copy. Values are never guessed: a holding without an
 * allowed live price counts at its purchase cost and the answer says `estimated`; a copy whose last pull failed is `stale`.
 */
object RiskSnapshotRules {
    fun of(ledger: LedgerCopy, balance: AccountSnapshot, base: PnlBase?, asOf: Instant): AccountRiskSnapshot {
        val summary = balance.summary
        val positions = balance.holdings.map { h ->
            RiskPosition(h.exchange, h.symbol, h.quantity, h.valuation ?: h.purchaseAmount ?: BigDecimal.ZERO, h.valuation == null)
        }
        // broker-virtual: totalAssets = valuation + all cash (held for open orders too); summary.cash is the orderable part.
        val allCash = summary.totalAssets?.let { total -> summary.valuation?.let { total - it } }
        val cashKnown = allCash != null || balance.holdings.isEmpty()
        val total = (allCash ?: summary.cash ?: BigDecimal.ZERO) + positions.sumOf { it.value }
        val estimated = !cashKnown || positions.any { it.estimated }
        return AccountRiskSnapshot(ledger.accountId, ledger.market, ledger.environment, ledger.currency, asOf, ledger.snapshotAt,
            ledger.status == CopyStatus.STALE, estimated, summary.cash, total, base?.let { total - it.totalAssets }, base?.totalAssets,
            base?.basis, positions)
    }
}
