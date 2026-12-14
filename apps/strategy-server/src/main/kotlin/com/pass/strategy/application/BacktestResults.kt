package com.pass.strategy.application

import com.pass.strategy.application.port.BarSeries
import com.pass.strategy.domain.backtest.BacktestOutcome
import com.pass.strategy.domain.backtest.BacktestTerms
import com.pass.strategy.domain.backtest.OrderStatus
import java.math.BigDecimal

/**
 * The stored result (07 A15-7). Amounts, quantities and rates are plain strings. At most [MAX_ORDERS] orders and
 * [MAX_POINTS] value points (evenly thinned, first and last kept). [visibility] and [attribution] say whose data it is:
 * the result is shown to its owner only (A15-2).
 */
object BacktestResults {
    const val MAX_ORDERS = 500
    const val MAX_POINTS = 400

    fun of(outcome: BacktestOutcome, series: BarSeries, interval: String, type: String?, terms: BacktestTerms): Map<String, Any?> {
        val firstOn = series.bars.getOrNull(series.bars.size - outcome.bars)?.date
        return linkedMapOf(
            "source" to series.source, "attribution" to series.attribution, "visibility" to series.visibility, "currency" to series.currency,
            "interval" to interval, "bars" to outcome.bars, "firstBarOn" to firstOn?.toString(), "lastBarOn" to series.bars.lastOrNull()?.date?.toString(),
            "initialCash" to text(outcome.initialCash), "finalValue" to text(outcome.finalValue), "cash" to text(outcome.cash),
            "holdingQuantity" to text(outcome.holdingQuantity), "returnRate" to text(outcome.returnRate),
            "maxDrawdownRate" to text(outcome.maxDrawdownRate), "totalFee" to text(outcome.totalFee), "totalTax" to text(outcome.totalTax),
            "filledOrders" to outcome.orders.count { it.status == OrderStatus.FILLED },
            "instrumentType" to type,
            "feeRates" to mapOf("commissionRate" to text(terms.commissionRate), "sellTaxRate" to text(terms.sellTaxRate)),
            "orders" to outcome.orders.take(MAX_ORDERS).map {
                mapOf("at" to it.at.toString(), "side" to it.side.name, "reason" to it.reason, "status" to it.status.name, "price" to it.price?.let(::text),
                    "quantity" to it.quantity?.let(::text), "amount" to it.amount?.let(::text), "fee" to it.fee?.let(::text), "tax" to it.tax?.let(::text),
                    "code" to it.code)
            },
            "equity" to thin(outcome.equity).map { mapOf("at" to it.at.toString(), "value" to text(it.value)) },
        )
    }

    private fun <T> thin(points: List<T>): List<T> {
        if (points.size <= MAX_POINTS) return points
        val step = (points.size - 1).toDouble() / (MAX_POINTS - 1)
        return (0 until MAX_POINTS).map { points[Math.round(it * step).toInt()] }
    }

    private fun text(value: BigDecimal): String = value.stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }.toPlainString()
}
