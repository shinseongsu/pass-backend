package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.MarketHours
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.application.port.QuoteBook
import com.pass.broker.virtual.domain.EntryType
import com.pass.broker.virtual.domain.LedgerRefusal
import com.pass.broker.virtual.domain.OrderTicket
import com.pass.broker.virtual.domain.Position
import com.pass.broker.virtual.domain.PositionKey
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.support.logging.TraceIds
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import org.springframework.stereotype.Component

/**
 * Accepts one new order inside the caller's transaction (09 6.2): checks the account, the session and the quote, then holds
 * cash (buy) or shares (sell) and writes RESERVE. A business refusal is stored as a REJECTED order so the same
 * `brokerRequestId` always gets the same answer. Fills happen later, on the next trade price (09 8장).
 */
@Component
class OrderAcceptance(
    private val accounts: AccountStore,
    private val balances: BalanceStore,
    private val orders: OrderStore,
    private val hours: MarketHours,
    private val quotes: QuoteBook,
    private val ledger: LedgerWriter,
    private val settings: VirtualSettings,
    private val log: VirtualLog,
    private val clock: Clock,
) {
    fun accept(userId: String, request: BrokerOrderRequest, hash: String): VirtualOrder {
        // Locked, not just read: a withdrawal closing this account at the same moment waits or is waited for (L-16).
        val account = accounts.lock(request.accountId)?.takeIf { it.ownedBy(userId) && it.market == request.market }
            ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
        val now = clock.instant()
        val order = VirtualOrder.accept(OrderTicket(request.orderId, request.brokerRequestId, request.clientOrderId, hash, account.accountId,
            request.side, request.orderType, request.symbol, request.exchange, OrderRequestCheck.quantityOf(request.quantity), request.price,
            OrderRequestCheck.tradeDate(account.market, now), now, TraceIds.current(), request.orderAmount, request.instrumentType))
        // P-03: remember whether this limit order crosses the latest fresh price at the moment it arrives.
        if (order.orderType == OrderType.LIMIT) order.marketableAt(freshPrice(account, order))
        val refusal = refusal(account, order) ?: try { hold(account, order); null } catch (failure: LedgerRefusal) { failure.code }
        if (refusal != null) order.reject(refusal)
        val saved = orders.insert(order)
        log.info(if (refusal == null) "virtual.order.accepted" else "virtual.order.rejected", "orderId" to order.orderId,
            "accountId" to account.accountId, "symbol" to order.symbol, "side" to order.side.name, "orderType" to order.orderType.name,
            "code" to refusal)
        return saved
    }

    private fun refusal(account: VirtualAccount, order: VirtualOrder): String? {
        if (!account.open) return "ACCOUNT_CLOSED"
        if (account.orderHold != null) return "ACCOUNT_ON_HOLD"
        if (settings.sessionBound(account.market) && hours.open(account.market) != true) return "MARKET_CLOSED"
        if (order.orderType == OrderType.MARKET && order.side == Side.BUY && freshPrice(account, order) == null) return "QUOTE_UNAVAILABLE"
        return tooSmall(account, order)
    }

    /**
     * The market's smallest order (coins: 5,000원, Upbit KRW market). Limit: price × quantity; market buy: the amount;
     * market sell: the latest fillable price × quantity, checked only when such a price is known (risk checked it too).
     */
    private fun tooSmall(account: VirtualAccount, order: VirtualOrder): String? {
        val min = settings.minOrderAmount[account.market] ?: return null
        val value = order.orderAmount ?: order.limitPrice?.let { it * order.quantity } ?: freshPrice(account, order)?.let { it * order.quantity }
        return if (value != null && value < min) "ORDER_AMOUNT_TOO_SMALL" else null
    }

    /** The latest price young enough to trade on, from a source allowed to fill this market (C-4: coins on Upbit only). */
    private fun freshPrice(account: VirtualAccount, order: VirtualOrder): BigDecimal? {
        val trade = quotes.latest(account.market, order.symbol)?.takeIf { settings.fills(account.market, it.sourceId) } ?: return null
        return trade.price.takeIf { Duration.between(trade.tradedAt, clock.instant()) <= settings.quoteMaxAge }
    }

    private fun hold(account: VirtualAccount, order: VirtualOrder) {
        val cash = balances.lockCash(account.accountId) ?: error("cash row missing for ${account.accountId}")
        val now = clock.instant()
        if (order.side == Side.BUY) {
            val fees = settings.fees(account.market, order.instrumentType)
            // C-2: an amount order holds its amount plus commission (기획 1-6); no market-order buffer is needed then.
            val amount = order.orderAmount?.let { fees.amountHold(it, account.currency.name) } ?: run {
                val price = order.limitPrice ?: requireNotNull(freshPrice(account, order))
                val buffer = if (order.orderType == OrderType.MARKET) settings.marketOrderBufferRate else BigDecimal.ZERO
                fees.buyHold(price, order.quantity, buffer, account.currency.name)
            }
            cash.reserve(amount)
            order.holds(amount, BigDecimal.ZERO)
            ledger.write(cash, LedgerWriter.Line(EntryType.RESERVE, reservedDelta = amount, symbol = order.symbol, orderId = order.orderId), now)
        } else {
            val position = balances.lockPosition(account.accountId, order.symbol)
                ?: Position(PositionKey(account.accountId, order.symbol), order.exchange)
            position.reserve(order.quantity)
            balances.save(position)
            order.holds(BigDecimal.ZERO, order.quantity)
            ledger.write(cash, LedgerWriter.Line(EntryType.RESERVE, symbol = order.symbol, reservedQuantityDelta = order.quantity,
                orderId = order.orderId), now)
        }
        balances.save(cash)
    }
}
