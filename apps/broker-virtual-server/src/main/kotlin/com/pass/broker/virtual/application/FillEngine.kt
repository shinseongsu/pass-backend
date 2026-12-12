package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.ExecutionEvents
import com.pass.broker.virtual.application.port.LedgerStore
import com.pass.broker.virtual.application.port.MarketHours
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.application.port.QuoteBook
import com.pass.broker.virtual.domain.AmountFill
import com.pass.broker.virtual.domain.EntryType
import com.pass.broker.virtual.domain.FillRule
import com.pass.broker.virtual.domain.LedgerRefusal
import com.pass.broker.virtual.domain.Position
import com.pass.broker.virtual.domain.PositionKey
import com.pass.broker.virtual.domain.TradePrice
import com.pass.broker.virtual.domain.VirtualFill
import com.pass.contracts.internal.broker.CryptoTrading
import com.pass.core.Market
import com.pass.core.Side
import com.pass.core.UuidV7
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * Virtual fills (09 8장). Each new trade price is kept in the quote book, then every open order of that symbol is tried
 * in its own transaction: lock order → cash → position, apply, ledger lines, `virtual_fill`, outbox `broker.execution`.
 * A fill that would break the ledger (e.g. a market buy whose price jumped past its 5% buffer) is rolled back and the
 * order keeps waiting. The same fill can never apply twice (`uk_ledger_fill`, and the order is no longer open).
 */
@Service
class FillEngine(
    private val accounts: AccountStore,
    private val balances: BalanceStore,
    private val orders: OrderStore,
    private val ledgerStore: LedgerStore,
    private val events: ExecutionEvents,
    private val hours: MarketHours,
    private val quotes: QuoteBook,
    private val ledger: LedgerWriter,
    private val settings: VirtualSettings,
    private val transactions: TransactionTemplate,
    private val log: VirtualLog,
    private val clock: Clock,
) {
    fun onTrades(prices: List<TradePrice>) {
        for (price in prices) {
            val market = Market.valueOf(price.market)
            quotes.put(price)
            if (settings.sessionBound(market) && hours.open(market) != true) continue
            // C-4: coins fill on Upbit prices only; another source's price values holdings but never fills.
            if (!settings.fills(market, price.sourceId)) continue
            for (orderId in orders.openIds(market, price.symbol)) tryFill(orderId, price)
        }
    }

    private fun tryFill(orderId: String, trade: TradePrice) {
        try {
            transactions.executeWithoutResult { fill(orderId, trade) }
        } catch (refusal: LedgerRefusal) {
            log.warn("virtual.fill.refused", "orderId" to orderId, "code" to refusal.code, "price" to trade.price.toPlainString())
        } catch (failure: RuntimeException) {
            log.warn("virtual.fill.failed", "orderId" to orderId, "errorClass" to failure.javaClass.simpleName)
        }
    }

    private fun fill(orderId: String, trade: TradePrice) {
        val order = orders.lock(orderId)?.takeIf { it.open } ?: return
        val now = clock.instant()
        val price = FillRule.price(order.orderType, order.side, order.limitPrice, trade, now, settings.quoteMaxAge,
            order.marketableOnEntry)
        if (price == null) {
            if (order.marketableOnEntry && FillRule.waits(order.orderType, order.side, order.limitPrice, trade, now, settings.quoteMaxAge)) {
                order.rested()
                orders.save(order)
            }
            return
        }
        val account = accounts.find(order.accountId) ?: return
        val currency = account.currency.name
        // C-2: an amount order buys amount ÷ price (8 decimals, cut); nothing at this price = keep waiting.
        val bought = order.orderAmount?.let { AmountFill.quantity(it, price) ?: return }
        val cash = balances.lockCash(order.accountId) ?: error("cash row missing for ${order.accountId}")
        val position = balances.lockPosition(order.accountId, order.symbol) ?: Position(PositionKey(order.accountId, order.symbol), order.exchange)
        // Coins: price × quantity cut at 8 decimals (기획 6-2). Stocks keep the exact product as before.
        val amount = if (account.market == Market.CRYPTO) AmountFill.value(bought ?: order.quantity, price) else price * order.quantity
        // B5: the order's instrument type picks the rates (국내 ETF·ETN: no sell tax); unknown = the market's default.
        val fees = settings.fees(account.market, order.instrumentType)
        val fee = fees.fee(amount, currency)
        val tax = fees.tax(order.side, amount, currency)
        val fillId = UuidV7.next(now.toEpochMilli()).toString()
        val held = order.fill(price, bought)
        fun line(type: EntryType, cashDelta: java.math.BigDecimal, quantity: java.math.BigDecimal? = null,
                 reservedQuantity: java.math.BigDecimal? = null) =
            LedgerWriter.Line(type, cashDelta = cashDelta, symbol = order.symbol, quantityDelta = quantity, reservedQuantityDelta = reservedQuantity,
                price = price, orderId = order.orderId, fillId = fillId)
        if (order.side == Side.BUY) {
            cash.release(held.cash)
            ledger.write(cash, LedgerWriter.Line(EntryType.RELEASE, reservedDelta = held.cash.negate(), symbol = order.symbol,
                orderId = order.orderId, fillId = fillId), now)
            cash.pay(amount)
            position.bought(order.quantity, price, if (account.market == Market.CRYPTO) CryptoTrading.SCALE else 4)
            ledger.write(cash, line(EntryType.BUY_FILL, amount.negate(), order.quantity), now)
        } else {
            position.sold(order.quantity)
            cash.receive(amount)
            ledger.write(cash, line(EntryType.SELL_FILL, amount, order.quantity.negate(), held.quantity.negate()), now)
        }
        if (fee.signum() > 0) { cash.pay(fee); ledger.write(cash, line(EntryType.FEE, fee.negate()), now) }
        if (tax.signum() > 0) { cash.pay(tax); ledger.write(cash, line(EntryType.TAX, tax.negate()), now) }
        balances.save(cash)
        balances.save(position)
        orders.save(order)
        val fill = VirtualFill(fillId, order.orderId, 1, order.quantity, price, fee, tax, trade.eventId, now)
        ledgerStore.append(fill)
        events.filled(order, account, fill)
        log.info("virtual.fill.applied", "orderId" to order.orderId, "accountId" to order.accountId, "symbol" to order.symbol,
            "side" to order.side.name, "price" to price.toPlainString(), "quantity" to order.quantity.toPlainString())
    }
}
