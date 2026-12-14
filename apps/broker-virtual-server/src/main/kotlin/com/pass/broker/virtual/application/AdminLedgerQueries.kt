package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.LedgerReads
import com.pass.broker.virtual.application.port.LedgerSearch
import com.pass.broker.virtual.domain.LedgerEntry
import java.math.BigDecimal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** One ledger line for operators (02 6.3.1): amounts as plain strings, IDs only — no account number exists anywhere. */
data class AdminLedgerLine(
    val entryId: String, val entryType: String, val cashDelta: String, val reservedDelta: String, val symbol: String?,
    val quantityDelta: String?, val price: String?, val orderId: String?, val actionId: String?, val cashAfter: String, val occurredAt: String,
)

data class AdminLedgerPage(val accountId: String, val market: String, val currency: String, val lines: List<AdminLedgerLine>, val nextCursor: String?)

/**
 * 원장 내역 for the admin screen (02 6.3.1), admin-server only. The account must belong to [userId] — the member the
 * operator opened — or it is "not found", so a mistyped account never shows someone else's money under this member.
 */
@Service
class AdminLedgerQueries(private val accounts: AccountStore, private val reads: LedgerReads) {
    @Transactional(readOnly = true)
    fun page(userId: String, search: LedgerSearch): AdminLedgerPage {
        val account = accounts.find(search.accountId)?.takeIf { it.userId == userId } ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
        val limit = search.limit.coerceIn(1, MAX_PAGE)
        val rows = reads.lines(search.copy(limit = limit + 1))
        val page = rows.take(limit)
        val next = if (rows.size > limit) page.last().let { "${it.occurredAt}_${it.entryId}" } else null
        return AdminLedgerPage(account.accountId, account.market.name, account.currency.name, page.map(::line), next)
    }

    private fun line(entry: LedgerEntry) = AdminLedgerLine(entry.entryId, entry.entryType.name, entry.cashDelta.plain(),
        entry.reservedDelta.plain(), entry.symbol, entry.quantityDelta?.plain(), entry.price?.plain(), entry.orderId, entry.actionId,
        entry.cashAfter.plain(), entry.occurredAt.toString())

    private fun BigDecimal.plain(): String = stripTrailingZeros().toPlainString()

    private companion object {
        const val MAX_PAGE = 200
    }
}
