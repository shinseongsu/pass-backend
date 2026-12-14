package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.CorporateActionService.Outcome
import com.pass.broker.virtual.application.port.AccountEvents
import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.CorporateActionStore
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.domain.CorporateActionEntry
import com.pass.broker.virtual.domain.CorporateActionRules
import com.pass.broker.virtual.domain.EntryKey
import com.pass.broker.virtual.domain.EntryType
import com.pass.contracts.internal.broker.CorporateActionApplyRequest
import java.time.Clock
import org.springframework.stereotype.Component

/**
 * 분할·병합 한 계좌 (09 4.2-2), inside the caller's transaction: lock the account, cancel the symbol's open orders (their
 * prices and quantities are in old shares — 실제 증권사도 분할 때 미체결 주문을 취소), then cash → position, one
 * `SPLIT_ADJUST` line with the quantity change and the cash for the part under one share.
 */
@Component
class SplitWork(
    private val accounts: AccountStore,
    private val orders: OrderStore,
    private val cancels: CancelWork,
    private val balances: BalanceStore,
    private val store: CorporateActionStore,
    private val ledger: LedgerWriter,
    private val events: AccountEvents,
    private val settings: CorporateActionSettings,
    private val log: VirtualLog,
    private val clock: Clock,
) {
    fun adjust(request: CorporateActionApplyRequest, accountId: String): Outcome {
        val account = accounts.lock(accountId)?.takeIf { it.open } ?: return Outcome.SKIPPED
        if (store.lock(request.actionId, accountId) != null) return Outcome.ALREADY
        val canceled = orders.openIdsOfAccount(accountId).filter { orders.find(it)?.symbol == request.symbol }
            .count { cancels.cancelLocked(it, account, CANCEL_REASON) }
        val cash = balances.lockCash(accountId) ?: error("cash row missing for $accountId")
        val position = balances.lockPosition(accountId, request.symbol)?.takeIf { it.quantity.signum() > 0 } ?: return Outcome.SKIPPED
        val before = position.quantity
        val result = CorporateActionRules.split(before, position.averagePrice, request.ratioFrom!!, request.ratioTo!!, settings.shareScale,
            settings.cashUnit(account.market))
        position.split(result.quantityAfter, result.averagePriceAfter)
        balances.save(position)
        if (result.fractionCash.signum() > 0) cash.receive(result.fractionCash)
        val now = clock.instant()
        ledger.write(cash, LedgerWriter.Line(EntryType.SPLIT_ADJUST, cashDelta = result.fractionCash, symbol = request.symbol,
            quantityDelta = result.quantityAfter - before, price = result.averagePriceAfter, actionId = request.actionId), now)
        balances.save(cash)
        val entry = CorporateActionEntry(EntryKey(request.actionId, accountId), account.userId, account.market.name, request.symbol,
            position.exchange, request.actionType, account.currency.name, before, null, null)
        entry.adjusted(result)
        store.insert(entry)
        events.corporateAction(account, entry, "SPLIT_ADJUSTED", now)
        log.info("virtual.split.adjusted", "actionId" to request.actionId, "accountId" to accountId, "symbol" to request.symbol,
            "quantityBefore" to before.toPlainString(), "quantityAfter" to result.quantityAfter.toPlainString(),
            "fractionCash" to result.fractionCash.toPlainString(), "canceledOrders" to canceled)
        return Outcome.APPLIED
    }

    private companion object {
        const val CANCEL_REASON = "CORPORATE_ACTION"
    }
}
