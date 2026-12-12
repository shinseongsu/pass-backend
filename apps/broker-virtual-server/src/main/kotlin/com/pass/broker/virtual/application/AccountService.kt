package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.ConsumedEvent
import com.pass.broker.virtual.application.port.ExecutionEvents
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.application.port.ProcessedEvents
import com.pass.broker.virtual.domain.CashBalance
import com.pass.broker.virtual.domain.CloseReason
import com.pass.broker.virtual.domain.EntryType
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.core.Market
import com.pass.core.UuidV7
import java.time.Clock
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.support.TransactionTemplate

/**
 * Opens and closes virtual accounts (09 7장). `auth.user.activated` opens one account per market with the opening cash
 * (settings, 임시값); `auth.user.withdrawn` cancels open orders and closes them. Both are idempotent.
 */
@Service
class AccountService(
    private val accounts: AccountStore,
    private val balances: BalanceStore,
    private val orders: OrderStore,
    private val processed: ProcessedEvents,
    private val events: ExecutionEvents,
    private val cancels: CancelWork,
    private val ledger: LedgerWriter,
    private val settings: VirtualSettings,
    private val log: VirtualLog,
    private val clock: Clock,
    private val transactions: TransactionTemplate,
) {
    @Transactional
    fun onActivated(group: String, event: ConsumedEvent, userId: String) {
        if (!processed.firstTime(group, event)) return log.info("virtual.event.duplicate", "eventId" to event.eventId)
        openMissing(userId)
    }

    @Transactional
    fun onWithdrawn(group: String, event: ConsumedEvent, userId: String) {
        if (!processed.firstTime(group, event)) return log.info("virtual.event.duplicate", "eventId" to event.eventId)
        for (found in accounts.ofUser(userId).filter { it.open }) {
            // Account row first (L-16): an order being accepted right now finishes before we look for open orders.
            val account = accounts.lock(found.accountId)?.takeIf { it.open } ?: continue
            orders.openIdsOfAccount(account.accountId).forEach { cancels.cancelLocked(it, account, "ACCOUNT_CLOSED") }
            account.close(clock.instant(), CloseReason.WITHDRAWN)
            accounts.save(account)
            log.info("virtual.account.closed", "accountId" to account.accountId, "userId" to userId)
        }
    }

    /**
     * The user's accounts. A signed-in user who has never had one (signed up before stage 8, when `auth.user` was not
     * delivered yet) gets them here, once; so does a market added later (19-d C-1: the coin account for users who joined
     * before it existed). A withdrawn user gets nothing new.
     * Several first reads at once (tabs, retries) race to open: `uk_virtual_account_open` lets one win and the others
     * read the winner's accounts (보안 점검 S-15), so nobody gets the opening cash twice.
     */
    fun accountsOf(userId: String): List<VirtualAccount> {
        // A lost race rolls back; the winner may not have committed yet, so look again a few times (S-15, 19-d three markets).
        repeat(OPEN_TRIES) { attempt ->
            val mine = accounts.ofUser(userId)
            if (mine.any { it.withdrawn } || Market.entries.all { market -> mine.any { it.market == market } }) return mine
            if (attempt > 0) Thread.sleep(RACE_PAUSE_MS * attempt)
            try {
                transactions.executeWithoutResult { openMissing(userId) }
            } catch (_: DataIntegrityViolationException) {
                log.info("virtual.account.open.raced", "userId" to userId)
            } catch (_: org.springframework.dao.PessimisticLockingFailureException) {
                // Several markets inserted at once can also deadlock on the unique key; the loser rolls back and looks again.
                log.info("virtual.account.open.raced", "userId" to userId, "reason" to "LOCK")
            }
        }
        return accounts.ofUser(userId)
    }

    /** The user's accounts as they are, never opening any (보안 L-27: account-server's copy reads with event user IDs). */
    @Transactional(readOnly = true)
    fun existingOf(userId: String): List<VirtualAccount> = accounts.ofUser(userId)

    private fun openMissing(userId: String) {
        val mine = accounts.ofUser(userId)
        if (mine.any { it.withdrawn }) return // withdrawn: never reopened by an event or a read
        for (market in Market.entries) {
            // An OPEN account, or (B4) one closed by a reset whose successor the reset itself opens, means nothing to do.
            if (mine.any { it.market == market }) continue
            val now = clock.instant()
            val currency = market.currency
            val account = accounts.save(VirtualAccount(UuidV7.next(now.toEpochMilli()).toString(), userId, market, currency, now))
            val opening = settings.openingCash[market] ?: error("pass.broker-virtual.opening-cash.$market is not set")
            val cash = balances.save(CashBalance(account.accountId, opening))
            ledger.write(cash, LedgerWriter.Line(EntryType.OPENING_DEPOSIT, cashDelta = opening), now)
            log.info("virtual.account.opened", "accountId" to account.accountId, "userId" to userId, "market" to market.name,
                "openingCash" to opening.toPlainString(), "provisional" to settings.provisional)
        }
    }

    private companion object {
        const val OPEN_TRIES = 4
        const val RACE_PAUSE_MS = 50L
    }
}
