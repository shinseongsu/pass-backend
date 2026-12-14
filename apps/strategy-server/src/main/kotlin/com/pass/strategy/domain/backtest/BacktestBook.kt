package com.pass.strategy.domain.backtest

import com.pass.core.Market
import com.pass.core.Side
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant

/**
 * The fake account of one run, with broker-virtual's money rules (07 A15-4, broker-virtual `FillEngine`·`FeeSchedule`·
 * `AmountFill`): fill amount = price × quantity (coins cut at 8 decimals); fee = amount × commission cut to the money
 * unit; a sell also pays the sell tax the same way. A buy is refused when cash cannot hold price × quantity × (1 + buffer)
 * + fee (rounded up, market orders) or the amount + fee (coin amount buys), a sell when the holding is short.
 */
class BacktestBook(private val market: Market, private val terms: BacktestTerms) {
    private val scale = BacktestTerms.moneyScale(market)
    var cash: BigDecimal = terms.initialCash
        private set
    var quantity: BigDecimal = BigDecimal.ZERO
        private set
    var totalFee: BigDecimal = BigDecimal.ZERO.setScale(scale)
        private set
    var totalTax: BigDecimal = BigDecimal.ZERO.setScale(scale)
        private set
    val orders = mutableListOf<BacktestOrder>()

    /** A quantity order at [price]; [market] true adds the market-order buffer to the cash check (05 6-7). */
    fun trade(at: Instant, side: Side, reason: String, price: BigDecimal, size: BigDecimal, marketOrder: Boolean): BacktestOrder {
        val amount = if (market == Market.CRYPTO) cut(size * price) else size * price
        refusal(side, amount, size, price, marketOrder)?.let { return record(at, side, reason, OrderStatus.REJECTED, price, size, amount, it) }
        return fill(at, side, reason, price, size, amount)
    }

    /** A coin market buy of a KRW [spend] (C-2): quantity = spend ÷ price cut at 8 decimals. */
    fun buyAmount(at: Instant, reason: String, price: BigDecimal, spend: BigDecimal): BacktestOrder {
        val hold = up(spend) + up(up(spend) * terms.commissionRate)
        val code = when {
            terms.minOrderAmount?.let { spend < it } == true -> "ORDER_AMOUNT_TOO_SMALL"
            hold > cash -> "INSUFFICIENT_CASH"
            else -> null
        }
        val bought = spend.divide(price, 8, RoundingMode.DOWN)
        if (code == null && bought.signum() == 0) return record(at, Side.BUY, reason, OrderStatus.SKIPPED, price, null, spend, "QUANTITY_ZERO")
        if (code != null) return record(at, Side.BUY, reason, OrderStatus.REJECTED, price, null, spend, code)
        return fill(at, Side.BUY, reason, price, bought, cut(bought * price))
    }

    fun record(at: Instant, side: Side, reason: String, status: OrderStatus, price: BigDecimal?, size: BigDecimal?, amount: BigDecimal?,
               code: String?): BacktestOrder = BacktestOrder(at, side, reason, status, price, size, amount, null, null, code).also { orders += it }

    /** Cash plus the holding at [price], cut to the money unit. */
    fun value(price: BigDecimal): BigDecimal = (cash + quantity * price).setScale(scale, RoundingMode.DOWN)

    private fun refusal(side: Side, amount: BigDecimal, size: BigDecimal, price: BigDecimal, marketOrder: Boolean): String? {
        if (terms.minOrderAmount?.let { amount < it } == true) return "ORDER_AMOUNT_TOO_SMALL"
        if (side == Side.SELL) return if (size > quantity) "INSUFFICIENT_QUANTITY" else null
        val buffer = if (marketOrder) terms.bufferRate else BigDecimal.ZERO
        val gross = up(price * size * (BigDecimal.ONE + buffer))
        return if (gross + up(gross * terms.commissionRate) > cash) "INSUFFICIENT_CASH" else null
    }

    private fun fill(at: Instant, side: Side, reason: String, price: BigDecimal, size: BigDecimal, amount: BigDecimal): BacktestOrder {
        val fee = down(amount * terms.commissionRate)
        val tax = if (side == Side.SELL) down(amount * terms.sellTaxRate) else BigDecimal.ZERO.setScale(scale)
        if (side == Side.BUY) {
            cash = cash - amount - fee
            quantity += size
        } else {
            cash = cash + amount - fee - tax
            quantity -= size
        }
        totalFee += fee
        totalTax += tax
        return BacktestOrder(at, side, reason, OrderStatus.FILLED, price, size, amount, fee, tax).also { orders += it }
    }

    private fun cut(value: BigDecimal) = value.setScale(8, RoundingMode.DOWN)

    private fun down(value: BigDecimal) = value.setScale(scale, RoundingMode.DOWN)

    private fun up(value: BigDecimal) = value.setScale(scale, RoundingMode.UP)
}
