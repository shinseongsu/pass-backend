package com.pass.account.application

import com.pass.account.application.port.AdminCopyReads
import com.pass.account.application.port.CopyStore
import com.pass.account.domain.Holding
import com.pass.account.domain.copy.LedgerCopy
import java.math.BigDecimal
import org.springframework.stereotype.Service

data class AdminBalanceView(
    val asOf: String, val cash: String?, val valuation: String?, val purchaseAmount: String?, val profit: String?, val totalAssets: String?,
)

data class AdminHoldingView(
    val symbol: String, val name: String, val exchange: String, val quantity: String, val available: String, val averagePrice: String?,
    val currentPrice: String?, val valuation: String?, val profit: String?, val profitRate: String?,
)

/** One virtual account of a member as the copy has it. [closeReason] RESET = an old round (초기화 이력). */
data class AdminAccountView(
    val accountId: String, val market: String, val environment: String, val currency: String, val generation: Int, val openedAt: String?,
    val closeReason: String?, val status: String, val snapshotAt: String?, val balance: AdminBalanceView?, val holdings: List<AdminHoldingView>,
)

/**
 * 회원별 가상계좌 for the admin screen (02 6.3.1), admin-server only. Copy values as stored: no live prices (the quote sharing
 * rules are about the owner's own screen) and no bootstrap from broker-virtual (a read never opens or changes an account).
 * Old rounds are listed for the reset history but without their last balance.
 */
@Service
class AdminAccountQueries(private val reads: AdminCopyReads, private val store: CopyStore) {
    fun accounts(userId: String): List<AdminAccountView> =
        reads.accountIds(userId).mapNotNull { store.ledger(userId, it) }.map { view(userId, it) }

    private fun view(userId: String, ledger: LedgerCopy): AdminAccountView {
        val snapshot = if (ledger.closeReason == null) store.balance(userId, ledger) else null
        val balance = snapshot?.let { s ->
            AdminBalanceView(s.updatedAt.toString(), s.summary.cash.plain(), s.summary.valuation.plain(), s.summary.purchaseAmount.plain(),
                s.summary.profit.plain(), s.summary.totalAssets.plain())
        }
        return AdminAccountView(ledger.accountId, ledger.market, ledger.environment, ledger.currency, ledger.generation,
            ledger.openedAt?.toString(), ledger.closeReason, ledger.status.name, ledger.snapshotAt?.toString(), balance,
            snapshot?.holdings.orEmpty().map(::holding))
    }

    private fun holding(h: Holding) = AdminHoldingView(h.symbol, h.name, h.exchange, h.quantity.plain()!!, h.availableQuantity.plain()!!,
        h.averagePrice.plain(), h.currentPrice.plain(), h.valuation.plain(), h.profit.plain(), h.profitRate.plain())

    private fun BigDecimal?.plain(): String? = this?.stripTrailingZeros()?.toPlainString()
}
