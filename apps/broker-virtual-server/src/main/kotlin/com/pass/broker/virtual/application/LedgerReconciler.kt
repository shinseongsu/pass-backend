package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.LedgerAudit
import com.pass.broker.virtual.application.port.LedgerHold
import com.pass.broker.virtual.domain.LedgerCheck
import com.pass.core.Market
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

data class LedgerRun(val market: String, val checked: Int, val mismatched: Int)

/** [hold] = the reason that was lifted, null when the account was not held. */
data class HoldRelease(val accountId: String, val released: Boolean, val hold: String?)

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

    fun holds(): List<LedgerHold> = audit.holds()

    /**
     * An operator lifts an account's hold (09 9장 "사람이 본다", 12단계). Never on trust: the account is checked again under
     * the same locks as [run], and the hold goes only when every total matches now; otherwise 409 and the hold stays.
     * The check's `ledger_check` line is committed either way and the 409 is thrown after the transaction (아키텍처 Q-4).
     * Releasing an account that is not held answers `released=false` (asking twice changes nothing).
     */
    fun release(accountId: String): HoldRelease {
        val outcome = transactions.execute {
            val account = accounts.lock(accountId)?.takeIf { it.open } ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
            val hold = account.orderHold ?: return@execute HoldRelease(accountId, released = false, hold = null) to emptyList<String>()
            balances.lockCash(accountId) ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
            val found = LedgerCheck.differences(audit.balances(accountId), audit.ledger(accountId))
            audit.record(accountId, account.market, found)
            if (found.isEmpty()) {
                account.releaseHold()
                accounts.save(account)
            }
            HoldRelease(accountId, released = found.isEmpty(), hold = hold) to found
        }!!
        val (release, differences) = outcome
        if (differences.isNotEmpty()) {
            log.warn("virtual.ledger.release_refused", "accountId" to accountId, "fields" to differences.joinToString(","))
            throw VirtualRequestRefused(409, "LEDGER_STILL_MISMATCHED")
        }
        if (release.released) log.warn("virtual.ledger.hold_released", "accountId" to accountId, "hold" to release.hold)
        return release
    }
}
