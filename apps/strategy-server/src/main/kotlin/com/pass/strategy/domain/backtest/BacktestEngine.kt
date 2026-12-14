package com.pass.strategy.domain.backtest

import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.strategy.domain.ChangeRates
import com.pass.strategy.domain.RuleGate
import com.pass.strategy.domain.RuleInputs
import com.pass.strategy.domain.RuleJudge
import com.pass.strategy.domain.StrategyParams
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.ZoneOffset

/**
 * Runs one strategy over past bars with fake orders (07 A15). Judging is the live code — [StrategyParams.PriceCondition.hit],
 * [RuleJudge], [RuleGate], the regular-buy schedule — and fills follow A15-4. Bars before [start] only warm the rules up
 * (no orders, no value points). Pure: the same bars and terms give the same outcome.
 */
class BacktestEngine(private val market: Market, private val size: BarSize, terms: BacktestTerms) {
    private val book = BacktestBook(market, terms)
    private val initial = terms.initialCash

    fun run(params: StrategyParams, bars: List<BacktestBar>, start: Int): BacktestOutcome {
        when (params) {
            is StrategyParams.PriceCondition -> priceCondition(params, bars, start)
            is StrategyParams.RegularBuy -> regularBuy(params, bars, start)
            is StrategyParams.Rule -> rule(params, bars, start)
        }
        return outcome(bars, start)
    }

    private fun priceCondition(p: StrategyParams.PriceCondition, bars: List<BacktestBar>, start: Int) {
        for (i in start until bars.size) {
            val bar = bars[i]
            if (p.expiresAt?.let { !bar.openAt.isBefore(it) } == true) return
            if (!p.hit(if (p.above) bar.high else bar.low)) continue
            // The bar opened past the condition: the first price is the open (a gap), otherwise the condition price itself.
            val entry = if (p.hit(bar.open)) bar.open else p.triggerPrice
            if (p.orderType == OrderType.MARKET) {
                order(bar, p.side, "CONDITION_HIT", entry, p.size.quantity, p.size.amount, marketOrder = true)
                return
            }
            val limit = p.orderPrice!!
            val crosses = if (p.side == Side.BUY) entry <= limit else entry >= limit
            if (crosses) { order(bar, p.side, "CONDITION_HIT", entry, p.size.quantity, null, marketOrder = false); return }
            resting(p, bars, i, limit)
            return
        }
    }

    /** A limit order that did not cross when it came in waits from the next bar; stocks are cancelled at the day's close (P-10). */
    private fun resting(p: StrategyParams.PriceCondition, bars: List<BacktestBar>, placed: Int, limit: BigDecimal) {
        val quantity = p.size.quantity!!
        for (j in placed + 1 until bars.size) {
            if (market != Market.CRYPTO && bars[j].date != bars[placed].date) break
            val reached = if (p.side == Side.BUY) bars[j].low <= limit else bars[j].high >= limit
            if (reached) { book.trade(bars[j].openAt, p.side, "CONDITION_HIT", limit, quantity, marketOrder = false); return }
        }
        val status = if (market == Market.CRYPTO) OrderStatus.OPEN else OrderStatus.CANCELLED
        book.record(bars[placed].openAt, p.side, "CONDITION_HIT", status, limit, quantity, null, if (status == OrderStatus.OPEN) "END_OF_PERIOD" else "END_OF_DAY")
    }

    private fun regularBuy(p: StrategyParams.RegularBuy, bars: List<BacktestBar>, start: Int) {
        if (start >= bars.size) return
        var due = p.schedule.nextOn(bars[start].date)
        for (i in start until bars.size) {
            val bar = bars[i]
            if (bar.date.isBefore(due)) continue
            if (market == Market.CRYPTO) book.buyAmount(bar.openAt, "REGULAR_BUY", bar.open, p.amount)
            else {
                val shares = p.sharesAt(bar.open)
                if (shares.signum() == 0) book.record(bar.openAt, Side.BUY, "REGULAR_BUY", OrderStatus.SKIPPED, bar.open, null, p.amount, "QUANTITY_ZERO")
                else book.trade(bar.openAt, Side.BUY, "REGULAR_BUY", bar.open, shares, marketOrder = true)
            }
            due = p.schedule.nextOn(bar.date.plusDays(1))
        }
    }

    /** Judged at each closed bar; an order goes at the next bar's open, as live orders go with the quote after the close. */
    private fun rule(p: StrategyParams.Rule, bars: List<BacktestBar>, start: Int) {
        val gate = RuleGate()
        val closes = bars.map { it.close }
        for (i in bars.indices) {
            val inputs = RuleInputs(closes.subList(0, i + 1), ChangeRates.of(bars[i].close, previousClose(bars, i)))
            val matched = RuleJudge.matches(p, inputs) ?: continue
            if (i < start) { gate.see(matched); continue }
            if (!gate.fire(matched, bars[i].openAt.plus(size.length), p.cooldownMinutes)) continue
            val next = bars.getOrNull(i + 1)
            if (next == null) { book.record(bars[i].openAt, p.side, "RULE_MATCHED", OrderStatus.SKIPPED, null, p.size.quantity, p.size.amount, "NO_NEXT_BAR"); continue }
            order(next, p.side, "RULE_MATCHED", next.open, p.size.quantity, p.size.amount, marketOrder = true)
        }
    }

    /** Day bars: the bar before. Coin minute bars: the last close of the previous UTC day (Upbit's day starts at UTC 0시). */
    private fun previousClose(bars: List<BacktestBar>, i: Int): BigDecimal? {
        if (size == BarSize.DAY) return bars.getOrNull(i - 1)?.close
        val day = bars[i].openAt.atZone(ZoneOffset.UTC).toLocalDate()
        return (i - 1 downTo 0).firstOrNull { bars[it].openAt.atZone(ZoneOffset.UTC).toLocalDate().isBefore(day) }?.let { bars[it].close }
    }

    private fun order(bar: BacktestBar, side: Side, reason: String, price: BigDecimal, quantity: BigDecimal?, amount: BigDecimal?, marketOrder: Boolean) {
        if (amount != null) book.buyAmount(bar.openAt, reason, price, amount)
        else book.trade(bar.openAt, side, reason, price, quantity!!, marketOrder)
    }

    /** The value after each bar from the start: the fills up to that bar replayed on the opening cash, at the bar's close. */
    private fun outcome(bars: List<BacktestBar>, start: Int): BacktestOutcome {
        val fills = book.orders.filter { it.status == OrderStatus.FILLED }.sortedBy { it.at }
        var cash = initial
        var held = BigDecimal.ZERO
        var next = 0
        val equity = (start until bars.size).map { i ->
            while (next < fills.size && !fills[next].at.isAfter(bars[i].openAt)) {
                val f = fills[next++]
                if (f.side == Side.BUY) { cash = cash - f.amount!! - f.fee!!; held += f.quantity!! }
                else { cash = cash + f.amount!! - f.fee!! - f.tax!!; held -= f.quantity!! }
            }
            EquityPoint(bars[i].openAt, (cash + held * bars[i].close).setScale(BacktestTerms.moneyScale(market), RoundingMode.DOWN))
        }
        val final = bars.lastOrNull()?.let { book.value(it.close) } ?: book.value(BigDecimal.ZERO)
        var peak = initial
        var drawdown = BigDecimal.ZERO
        for (point in equity) {
            peak = peak.max(point.value)
            if (peak.signum() > 0) drawdown = drawdown.max((peak - point.value).multiply(HUNDRED).divide(peak, 2, RoundingMode.HALF_UP))
        }
        val rate = (final - initial).multiply(HUNDRED).divide(initial, 2, RoundingMode.HALF_UP)
        return BacktestOutcome(initial, final, book.cash, book.quantity, rate, drawdown, book.totalFee, book.totalTax, book.orders.toList(),
            equity, (bars.size - start).coerceAtLeast(0))
    }

    private companion object {
        val HUNDRED = BigDecimal(100)
    }
}
