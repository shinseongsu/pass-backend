package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.LedgerAudit
import com.pass.broker.virtual.domain.LedgerCheck
import com.pass.core.Market
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

data class LedgerRun(val market: String, val checked: Int, val mismatched: Int)

/**
 * 원장 대사 (09 9장): every open account of a market, one transaction each. The account and its cash row are locked first
 * (the same order as new orders and fills), so nothing moves while the two totals are read. A difference is never
 * corrected here: the account's new orders stop (`ACCOUNT_ON_HOLD`) and an ERROR log asks a person to look.
 */
@Service
class LedgerReconciler(
    private val audit: LedgerAudit,
    private val accounts: AccountStore,
    private val balances: BalanceStore,
    private val transactions: TransactionTemplate,
    private val log: VirtualLog,
) {
    fun run(market: Market): LedgerRun {
        var mismatched = 0
        val ids = audit.openAccountIds(market)
        ids.forEach { accountId ->
            val differences = transactions.execute {
                val account = accounts.lock(accountId) ?: return@execute emptyList()
                balances.lockCash(accountId) ?: return@execute emptyList()
                val found = LedgerCheck.differences(audit.balances(accountId), audit.ledger(accountId))
                audit.record(accountId, market, found)
                if (found.isNotEmpty()) {
                    account.hold("LEDGER_MISMATCH")
                    accounts.save(account)
                }
                found
            }!!
            if (differences.isNotEmpty()) {
                mismatched++
                log.error("virtual.ledger.mismatch", "accountId" to accountId, "market" to market.name, "fields" to differences.joinToString(","))
            }
        }
        log.info("virtual.ledger.checked", "market" to market.name, "checked" to ids.size, "mismatched" to mismatched)
        return LedgerRun(market.name, ids.size, mismatched)
    }
}
