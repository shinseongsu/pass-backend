package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.BalanceStore
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.application.port.QuoteBook
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.contracts.internal.broker.BalanceHolding
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BalanceSummary
import com.pass.contracts.internal.broker.CryptoTrading
import com.pass.core.Broker
import com.pass.core.Market
import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Balance and order list of one virtual account, only for its owner (09 6.3: anyone else gets 404). Holdings are valued
 * with the last trade price the fill engine saw. Only prices allowed for the owner's own account reach it (KIS yes,
 * Toss·KRX no: `MarketQuoteListener`, 사용자 결정 2026-12-09); no price = null with `priceStatus=NO_QUOTE`, never guessed.
 */
@Service
class BalanceService(
    private val accounts: AccountStore,
    private val balances: BalanceStore,
    private val orders: OrderStore,
    private val quotes: QuoteBook,
    private val clock: Clock,
) {
    @Transactional(readOnly = true)
    fun balance(userId: String?, accountId: String): BalanceSnapshot {
        val account = owned(userId, accountId)
        val cash = balances.cash(accountId) ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
        val holdings = balances.positions(accountId).filter { it.quantity.signum() > 0 }.map { position ->
            val trade = quotes.latest(account.market, position.key.symbol)
            // 사용자 결정 2026-12-09 (D-1): a balance is only ever answered to its owner (owned() above), so the owner sees
            // prices from OWNER_ONLY sources too; the status says so. Nothing here reaches another user's screen.
            val current = trade?.price
            val status = when { trade == null -> "NO_QUOTE"; !trade.shared -> "OWNER_ONLY"; else -> null }
            val purchase = scaled(account, position.averagePrice * position.quantity)
            val valuation = current?.let { scaled(account, it * position.quantity) }
            val profit = valuation?.minus(purchase)
            BalanceHolding(position.key.symbol, position.key.symbol, position.exchange, position.quantity, position.available,
                position.averagePrice, current, purchase, valuation, profit, profit?.let { rate(it, purchase) }, null, status)
        }
        val purchase = holdings.sumOf { it.purchaseAmount ?: BigDecimal.ZERO }
        val valuation = if (holdings.all { it.valuation != null }) holdings.sumOf { it.valuation!! } else null
        val profit = valuation?.minus(purchase)
        return BalanceSnapshot(InvestEnvironment.virtualFor(account.market).id, Broker.VIRTUAL, clock.instant(), account.currency,
            BalanceSummary(valuation, purchase, profit, cash.available, valuation?.plus(cash.total)), holdings)
    }

    @Transactional(readOnly = true)
    fun orders(userId: String?, accountId: String, limit: Int): List<VirtualOrder> {
        owned(userId, accountId)
        return orders.recent(accountId, limit.coerceIn(1, 100))
    }

    /**
     * One order of the user's own account (결정 C3, 03 13-3 ⑤): account-server asks about an old open copy line that is not in
     * the latest 50. `404 ORDER_NOT_FOUND` = broker-virtual has no such order in this account (the line is fake or lost).
     */
    @Transactional(readOnly = true)
    fun order(userId: String?, accountId: String, orderId: String): VirtualOrder {
        owned(userId, accountId)
        return orders.find(orderId)?.takeIf { it.accountId == accountId } ?: throw VirtualRequestRefused(404, "ORDER_NOT_FOUND")
    }

    @Transactional(readOnly = true)
    fun cashTotal(accountId: String): BigDecimal? = balances.cash(accountId)?.total

    /** Coins keep 8 decimals of KRW (C-6); stock products have at most 4 and stay as they are. */
    private fun scaled(account: VirtualAccount, value: BigDecimal): BigDecimal =
        if (account.market == Market.CRYPTO) value.setScale(CryptoTrading.SCALE, RoundingMode.DOWN) else value

    private fun owned(userId: String?, accountId: String): VirtualAccount =
        accounts.find(accountId)?.takeIf { it.ownedBy(userId) } ?: throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")

    private fun rate(profit: BigDecimal, purchase: BigDecimal): BigDecimal? =
        if (purchase.signum() == 0) null else profit.multiply(BigDecimal(100)).divide(purchase, 2, RoundingMode.HALF_UP)
}
