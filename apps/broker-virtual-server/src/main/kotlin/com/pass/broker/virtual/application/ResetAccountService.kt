package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountEvents
import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.MarketHours
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.domain.CashBalance
import com.pass.broker.virtual.domain.CloseReason
import com.pass.broker.virtual.domain.EntryType
import com.pass.contracts.internal.broker.AccountResetResult
import com.pass.core.InvestEnvironment
import com.pass.core.UuidV7
import java.time.Clock
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * 계좌 초기화 (결정 B4, 09 4.2-1; coins C-15). One transaction: lock the account row (L-16 order: account → order → cash →
 * position) → the market must be closed (stocks; coins never close) → once a day per market (local date) → cancel every
 * open order (`ACCOUNT_RESET`, like withdrawal) → close the old account (`RESET`) → open the next round with the opening
 * cash → outbox `broker.execution` cancels and `broker.account.reset`. The old round's ledger, fills and orders stay.
 */
@Service
class ResetAccountService(
    private val accounts: AccountStore,
    private val balances: BalanceStore,
    private val orders: OrderStore,
    private val cancels: CancelWork,
    private val ledger: LedgerWriter,
    private val hours: MarketHours,
    private val events: AccountEvents,
    private val settings: VirtualSettings,
    private val log: VirtualLog,
    private val clock: Clock,
    private val transactions: TransactionTemplate,
) {
    fun reset(userId: String?, accountId: String): AccountResetResult {
        val user = userId ?: throw VirtualRequestRefused(400, "USER_REQUIRED")
        return try {
            transactions.execute { resetLocked(user, accountId) }!!
        } catch (refused: VirtualRequestRefused) {
            log.info("virtual.account.reset.refused", "accountId" to accountId, "code" to refused.code)
            throw refused
        } catch (_: DataIntegrityViolationException) {
            // Another open account of the pair appeared at the same moment (should not happen under the row lock).
            log.warn("virtual.account.reset.conflict", "accountId" to accountId)
            throw VirtualRequestRefused(409, "RESET_CONFLICT")
        }
    }

    private fun resetLocked(userId: String, accountId: String): AccountResetResult {
        val account = accounts.lock(accountId)?.takeIf { it.ownedBy(userId) } ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
        if (!account.open) throw VirtualRequestRefused(409, "ACCOUNT_CLOSED")
        val market = account.market
        // Stocks only while the market is closed; unknown (instrument down) counts as open. Coins trade all day (C-15).
        if (settings.sessionBound(market) && hours.open(market) != false) throw VirtualRequestRefused(409, "RESET_MARKET_OPEN")
        val now = clock.instant()
        if (account.resetOn(now)) throw VirtualRequestRefused(409, "RESET_ALREADY_TODAY")
        val canceled = orders.openIdsOfAccount(account.accountId).count { cancels.cancelLocked(it, account, "ACCOUNT_RESET") }
        account.close(now, CloseReason.RESET)
        accounts.saveNow(account)
        val next = accounts.save(account.successor(UuidV7.next(now.toEpochMilli()).toString(), now))
        val opening = settings.openingCash[market] ?: error("pass.broker-virtual.opening-cash.$market is not set")
        val cash = balances.save(CashBalance(next.accountId, opening))
        ledger.write(cash, LedgerWriter.Line(EntryType.OPENING_DEPOSIT, cashDelta = opening), now)
        events.reset(account, next, opening, canceled)
        log.info("virtual.account.reset", "accountId" to account.accountId, "newAccountId" to next.accountId, "userId" to userId,
            "market" to market.name, "generation" to next.generation, "canceledOrders" to canceled, "openingCash" to opening.toPlainString())
        return AccountResetResult(next.accountId, account.accountId, market, InvestEnvironment.virtualFor(market).id, next.generation,
            next.openedAt, canceled)
    }
}
