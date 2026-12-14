package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountEvents
import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.CorporateActionStore
import com.pass.broker.virtual.application.port.Holder
import com.pass.broker.virtual.domain.CorporateActionEntry
import com.pass.broker.virtual.domain.CorporateActionRules
import com.pass.broker.virtual.domain.EntryKey
import com.pass.broker.virtual.domain.EntryStatus
import com.pass.contracts.internal.broker.CorporateActionApplyRequest
import com.pass.contracts.internal.broker.CorporateActionApplyRequest.Steps
import com.pass.contracts.internal.broker.CorporateActionApplyResult
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * 권리 반영 (아키텍처 F-11, 09 4.2-2): corporate-action-server names the action and the step; this server finds the accounts
 * and changes each one in its own transaction, keyed (actionId, accountId) so a repeated call changes nothing. Lock order as
 * everywhere: account → order → cash → position. Splits run in [SplitWork].
 */
@Service
class CorporateActionService(
    private val accounts: AccountStore,
    private val store: CorporateActionStore,
    private val ledger: LedgerWriter,
    private val balances: com.pass.broker.virtual.application.port.BalanceStore,
    private val events: AccountEvents,
    private val splits: SplitWork,
    private val settings: CorporateActionSettings,
    private val log: VirtualLog,
    private val clock: Clock,
    private val transactions: TransactionTemplate,
) {
    enum class Outcome { APPLIED, ALREADY, SKIPPED }

    fun apply(request: CorporateActionApplyRequest): CorporateActionApplyResult {
        CorporateActionChecks.check(request, settings)
        val outcomes = when (request.step) {
            Steps.ENTITLE -> store.holdersBefore(request.market, request.symbol, request.cutoff!!)
                .map { holder -> once(request) { entitle(request, holder) } }
            Steps.PAY -> store.accountsOf(request.actionId, EntryStatus.ENTITLED).map { account -> once(request) { pay(request, account) } }
            else -> store.holdersNow(request.market, request.symbol).map { account -> once(request) { splits.adjust(request, account) } }
        }
        val result = CorporateActionApplyResult(request.actionId, request.step, outcomes.size, outcomes.count { it == Outcome.APPLIED },
            outcomes.count { it == Outcome.ALREADY }, outcomes.count { it == Outcome.SKIPPED })
        log.info("virtual.corporate-action.applied", "actionId" to request.actionId, "step" to request.step, "symbol" to request.symbol,
            "market" to request.market.name, "accounts" to result.accounts, "applied" to result.applied, "already" to result.already,
            "skipped" to result.skipped)
        return result
    }

    private fun once(request: CorporateActionApplyRequest, work: () -> Outcome): Outcome = try {
        transactions.execute { work() }!!
    } catch (failure: org.springframework.dao.DataIntegrityViolationException) {
        // The unique keys (entry, ledger action line) refused a second write that raced this one: it is already done.
        log.warn("virtual.corporate-action.duplicate", "actionId" to request.actionId, "step" to request.step)
        Outcome.ALREADY
    }

    /** The holding just before the ex-date fixes the dividend; the money waits for PAY (the pay date). */
    private fun entitle(request: CorporateActionApplyRequest, holder: Holder): Outcome {
        val account = accounts.lock(holder.accountId)?.takeIf { it.open } ?: return Outcome.SKIPPED
        if (store.lock(request.actionId, account.accountId) != null) return Outcome.ALREADY
        val amounts = CorporateActionRules.dividend(holder.quantity, request.cashPerShare!!, settings.cashUnit(account.market),
            settings.taxOf(account.market))
        val entry = CorporateActionEntry(EntryKey(request.actionId, account.accountId), account.userId, account.market.name, request.symbol,
            holder.exchange, request.actionType, account.currency.name, holder.quantity, request.cashPerShare, request.payDate)
        entry.entitle(amounts)
        store.insert(entry)
        events.corporateAction(account, entry, "DIVIDEND_ENTITLED", clock.instant())
        log.info("virtual.dividend.entitled", "actionId" to request.actionId, "accountId" to account.accountId, "symbol" to request.symbol,
            "quantity" to holder.quantity.toPlainString(), "gross" to amounts.gross.toPlainString(), "tax" to amounts.tax.toPlainString())
        return Outcome.APPLIED
    }

    /** Ledger `DIVIDEND` (+gross) then `TAX` (−withheld), both naming the action. A closed account is skipped and says so. */
    private fun pay(request: CorporateActionApplyRequest, accountId: String): Outcome {
        val account = accounts.lock(accountId) ?: return Outcome.SKIPPED
        val entry = store.lock(request.actionId, accountId) ?: return Outcome.SKIPPED
        if (entry.status != EntryStatus.ENTITLED) return Outcome.ALREADY
        val now = clock.instant()
        if (!account.open) {
            entry.skipped("ACCOUNT_CLOSED")
            store.save(entry)
            log.info("virtual.dividend.skipped", "actionId" to request.actionId, "accountId" to accountId, "reason" to "ACCOUNT_CLOSED")
            return Outcome.SKIPPED
        }
        val cash = balances.lockCash(accountId) ?: error("cash row missing for $accountId")
        val gross = entry.grossAmount!!
        val tax = entry.taxAmount!!
        cash.receive(gross)
        ledger.write(cash, LedgerWriter.Line(com.pass.broker.virtual.domain.EntryType.DIVIDEND, cashDelta = gross, symbol = entry.symbol,
            price = entry.cashPerShare, actionId = request.actionId), now)
        if (tax.signum() > 0) {
            cash.pay(tax)
            ledger.write(cash, LedgerWriter.Line(com.pass.broker.virtual.domain.EntryType.TAX, cashDelta = tax.negate(), symbol = entry.symbol,
                actionId = request.actionId), now)
        }
        balances.save(cash)
        entry.paid(now)
        store.save(entry)
        events.corporateAction(account, entry, "DIVIDEND_PAID", now)
        log.info("virtual.dividend.paid", "actionId" to request.actionId, "accountId" to accountId, "symbol" to entry.symbol,
            "gross" to gross.toPlainString(), "tax" to tax.toPlainString(), "net" to entry.netAmount?.toPlainString())
        return Outcome.APPLIED
    }
}
