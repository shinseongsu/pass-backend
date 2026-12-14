package com.pass.broker.virtual.application.port

import com.pass.broker.virtual.domain.CashBalance
import com.pass.broker.virtual.domain.LedgerEntry
import com.pass.broker.virtual.domain.Position
import com.pass.broker.virtual.domain.TradePrice
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.broker.virtual.domain.VirtualFill
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.core.Market

/** Accounts. Callers run inside a transaction. */
interface AccountStore {
    fun ofUser(userId: String): List<VirtualAccount>
    fun find(accountId: String): VirtualAccount?
    /**
     * `SELECT ... FOR UPDATE` on the account row. A new order and a withdrawal both take it first, so an order can never be
     * accepted into an account that is being closed (보안 점검 L-16). Lock order: account → order → cash → position.
     */
    fun lock(accountId: String): VirtualAccount?
    fun save(account: VirtualAccount): VirtualAccount
    /** Written now, not at commit: a reset closes the old row before the new OPEN row goes in (`uk_virtual_account_open`). */
    fun saveNow(account: VirtualAccount): VirtualAccount
}

/** Cash and positions. `lock*` reads with `SELECT ... FOR UPDATE` (09 8장 8번); always cash before positions. */
interface BalanceStore {
    fun lockCash(accountId: String): CashBalance?
    fun cash(accountId: String): CashBalance?
    fun lockPosition(accountId: String, symbol: String): Position?
    fun positions(accountId: String): List<Position>
    fun save(cash: CashBalance): CashBalance
    fun save(position: Position): Position
}

interface OrderStore {
    fun lock(orderId: String): VirtualOrder?
    fun find(orderId: String): VirtualOrder?
    fun byRequest(brokerRequestId: String): VirtualOrder?
    /** A new order: always an INSERT, so a second row with the same order ID or `brokerRequestId` fails (never merges). */
    fun insert(order: VirtualOrder): VirtualOrder
    fun save(order: VirtualOrder): VirtualOrder
    /** Open orders for one symbol in one market, the fill engine's lookup (index `ix_virtual_order_open`). */
    fun openIds(market: Market, symbol: String): List<String>
    /** Open orders of [market] accepted on or before [lastDate] (market-local trade date): the day-end cancel (P-10). */
    fun openIdsUpTo(market: Market, lastDate: java.time.LocalDate): List<String>
    fun openIdsOfAccount(accountId: String): List<String>
    fun recent(accountId: String, limit: Int): List<VirtualOrder>
}

/** Ledger lines and fills: insert only. */
interface LedgerStore {
    fun append(entry: LedgerEntry)
    fun append(fill: VirtualFill)
}

/** `processed_event` (01 4.4): false when this consumer group already handled the event. */
interface ProcessedEvents {
    fun firstTime(group: String, record: ConsumedEvent): Boolean
}

data class ConsumedEvent(
    val eventId: String, val eventType: String, val topic: String, val partition: Int, val offset: Long,
    val aggregateId: String, val aggregateVersion: Long,
)

/** `broker.execution` through the outbox, in the caller's transaction (09 7장). */
interface ExecutionEvents {
    fun filled(order: VirtualOrder, account: VirtualAccount, fill: VirtualFill)
    fun canceled(order: VirtualOrder, account: VirtualAccount, reason: String)
}

/** `broker.account` through the outbox, in the caller's transaction (결정 B4). */
interface AccountEvents {
    fun reset(previous: VirtualAccount, next: VirtualAccount, openingCash: java.math.BigDecimal, canceledOrders: Int)
    /** `broker.account.corporate-action` (09 4.2-2): [kind] DIVIDEND_ENTITLED, DIVIDEND_PAID or SPLIT_ADJUSTED. */
    fun corporateAction(account: VirtualAccount, entry: com.pass.broker.virtual.domain.CorporateActionEntry, kind: String, at: java.time.Instant)
}

/** Regular session now? null = unknown (instrument down); callers treat unknown as closed. */
interface MarketHours {
    fun open(market: Market): Boolean?
}

/** Last trade price per symbol, filled from `market.quote` (09 3장 QuoteSource). Memory only. */
interface QuoteBook {
    fun latest(market: Market, symbol: String): TradePrice?
    fun put(price: TradePrice)
}

/** 원장 대사 reads (09 9장): the balance tables and the ledger sums of one account, and the record of a run. */
interface LedgerAudit {
    fun openAccountIds(market: Market): List<String>
    fun balances(accountId: String): com.pass.broker.virtual.domain.LedgerTotals
    fun ledger(accountId: String): com.pass.broker.virtual.domain.LedgerTotals
    fun record(accountId: String, market: Market, differences: List<String>)
    /** Open accounts whose new orders are stopped, with their last MISMATCH check (operators, 12단계). */
    fun holds(): List<LedgerHold>
}

/** One held account for operators: IDs, market, why, and the totals that differed at the last check (no amounts of money). */
data class LedgerHold(val accountId: String, val userId: String, val market: String, val hold: String, val differences: List<String>,
                      val checkedAt: java.time.Instant?)

/** 권리 (09 4.2-2). Entries are keyed (actionId, accountId); holder lookups read the ledger and positions with plain SQL. */
interface CorporateActionStore {
    /** `SELECT ... FOR UPDATE` on one entry, null when the account has none for this action. */
    fun lock(actionId: String, accountId: String): com.pass.broker.virtual.domain.CorporateActionEntry?
    fun insert(entry: com.pass.broker.virtual.domain.CorporateActionEntry)
    fun save(entry: com.pass.broker.virtual.domain.CorporateActionEntry)
    /** Open accounts of [market] whose ledger held [symbol] just before [cutoff]: account ID → quantity (> 0). */
    fun holdersBefore(market: Market, symbol: String, cutoff: java.time.Instant): List<Holder>
    /** Open accounts of [market] holding [symbol] now (quantity > 0). */
    fun holdersNow(market: Market, symbol: String): List<String>
    /** Accounts with an entry of [actionId] in [status]. */
    fun accountsOf(actionId: String, status: com.pass.broker.virtual.domain.EntryStatus): List<String>
    fun ofAccount(accountId: String, limit: Int): List<com.pass.broker.virtual.domain.CorporateActionEntry>
    /** Distinct symbols held in open accounts of [market]. */
    fun heldSymbols(market: Market): List<String>
}

/** One account that held a symbol: its ledger quantity at the cutoff, and the exchange of its position row (if any). */
data class Holder(val accountId: String, val quantity: java.math.BigDecimal, val exchange: String?)

/** Operators' ledger search (02 6.3.1). The cursor is the last line of the page before: (occurredAt, entryId), newest first. */
data class LedgerSearch(
    val accountId: String, val types: Set<com.pass.broker.virtual.domain.EntryType>, val from: java.time.Instant?, val to: java.time.Instant?,
    val before: Pair<java.time.Instant, String>?, val limit: Int,
)

/** Read-only ledger lines for operators. */
interface LedgerReads {
    fun lines(search: LedgerSearch): List<LedgerEntry>
}
