package com.pass.strategy.domain.backtest

import com.pass.core.Market
import com.pass.core.Side
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** One past bar (07 A15-1). [date]: the market's own trading day. */
data class BacktestBar(val openAt: Instant, val date: LocalDate, val open: BigDecimal, val high: BigDecimal, val low: BigDecimal,
                       val close: BigDecimal)

/** Bar sizes a backtest runs on (07 A15-1). */
enum class BarSize(val code: String, val length: Duration) {
    DAY("1d", Duration.ofDays(1)), MINUTE("1m", Duration.ofMinutes(1));

    companion object {
        fun of(code: String?): BarSize? = entries.firstOrNull { it.code == code }
    }
}

/**
 * The virtual account's rules a backtest uses (07 A15-4, 결정 B3·B5, 코인 C-1·C-5): the opening cash, the commission and
 * sell tax of the instrument's type, the market order buffer, the smallest order. Read from broker-virtual's terms.
 */
data class BacktestTerms(val initialCash: BigDecimal, val commissionRate: BigDecimal, val sellTaxRate: BigDecimal, val bufferRate: BigDecimal,
                         val minOrderAmount: BigDecimal?) {
    companion object {
        /** Money unit of the account: whole won, cents, 8 decimals for the coin account (broker-virtual `Money`). */
        fun moneyScale(market: Market): Int = when (market) { Market.DOMESTIC -> 0; Market.OVERSEAS -> 2; Market.CRYPTO -> 8 }
    }
}

enum class OrderStatus { FILLED, REJECTED, CANCELLED, SKIPPED, OPEN }

/** One fake order of the run. Prices and amounts are what the virtual account would have used. */
data class BacktestOrder(
    val at: Instant, val side: Side, val reason: String, val status: OrderStatus, val price: BigDecimal?, val quantity: BigDecimal?,
    val amount: BigDecimal?, val fee: BigDecimal?, val tax: BigDecimal?, val code: String? = null,
)

data class EquityPoint(val at: Instant, val value: BigDecimal)

/** What a run gives (07 A15-7): the numbers, every order, the value after each bar from the start day. */
data class BacktestOutcome(
    val initialCash: BigDecimal, val finalValue: BigDecimal, val cash: BigDecimal, val holdingQuantity: BigDecimal,
    val returnRate: BigDecimal, val maxDrawdownRate: BigDecimal, val totalFee: BigDecimal, val totalTax: BigDecimal,
    val orders: List<BacktestOrder>, val equity: List<EquityPoint>, val bars: Int,
)
