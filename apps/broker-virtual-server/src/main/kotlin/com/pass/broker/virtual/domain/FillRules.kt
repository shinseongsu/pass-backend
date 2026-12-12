package com.pass.broker.virtual.domain

import com.pass.contracts.internal.broker.CryptoTrading
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant

/**
 * A trade price from `market.quote` that its source lets us use for the owner's own account (사용자 결정 2026-12-09,
 * `OwnAccountQuoteUse`; others never get here). [shared] = `visibility=SHARED`: may be shown to any user; otherwise the
 * owner's balance marks it `OWNER_ONLY` (D-1).
 */
data class TradePrice(val market: String, val symbol: String, val price: BigDecimal, val tradedAt: Instant, val eventId: String,
                      val shared: Boolean = true, val sourceId: String? = null)

/**
 * Virtual fill rules (09 8장), deterministic: the same price sequence gives the same result.
 * - Market order: the whole quantity at the next trade price.
 * - Limit buy fills when price <= limit, limit sell when price >= limit.
 * - Fill price of a limit order (사용자 결정 2026-12-09, 기획 제안 P-03 채택; KRX 매매체결 원칙: 가격 우선·시간 우선, 들어온
 *   주문은 먼저 걸려 있던 상대 호가의 가격으로 체결):
 *   - [marketableOnEntry] (could trade the moment it arrived): the opposite side's price — buy: ask 1 if known, else the
 *     trade price; sell: bid 1 if known, else the trade price — and never worse than the limit (buy ≤ limit, sell ≥ limit).
 *     broker-virtual receives no order book yet, so today this is always the trade price (09 8장 4번).
 *   - A limit order that waited (resting) fills at its own limit price: it was the earlier order in the book.
 * - 단일가·VI 구간 구분(기획 제안 P-02), 상·하한가 체결 보류(P-04)는 검토 대기라 넣지 않았다.
 * - A price older than [maxAge] never fills (09 8장 2번, 시세 나이 10초).
 */
object FillRule {
    fun price(orderType: OrderType, side: Side, limit: BigDecimal?, trade: TradePrice, now: Instant, maxAge: Duration,
              marketableOnEntry: Boolean = false, opposite: BigDecimal? = null): BigDecimal? {
        if (trade.price.signum() <= 0 || Duration.between(trade.tradedAt, now) > maxAge) return null
        if (orderType == OrderType.MARKET) return trade.price
        val limitPrice = requireNotNull(limit) { "a limit order has a price" }
        val crosses = if (side == Side.BUY) trade.price <= limitPrice else trade.price >= limitPrice
        if (!crosses) return null
        if (!marketableOnEntry) return limitPrice
        val against = opposite?.takeIf { it.signum() > 0 } ?: trade.price
        return if (side == Side.BUY) against.min(limitPrice) else against.max(limitPrice)
    }

    /**
     * 아키텍처 G-4: a fresh trade price that does not cross the limit means the order is now resting in the book. From then
     * on it is no longer "came in crossing": when it fills later it fills at its own limit (09 8장 4번).
     */
    fun waits(orderType: OrderType, side: Side, limit: BigDecimal?, trade: TradePrice, now: Instant, maxAge: Duration): Boolean {
        if (orderType != OrderType.LIMIT || limit == null) return false
        if (trade.price.signum() <= 0 || Duration.between(trade.tradedAt, now) > maxAge) return false
        return if (side == Side.BUY) trade.price > limit else trade.price < limit
    }
}

/**
 * Money rounding: KRW stock accounts whole won, USD cents, the coin account 8 decimals (19-d C-6: Upbit keeps fees and
 * balances below one won, e.g. a 7.7886원 fee). Reservations round up, payouts round down.
 */
object Money {
    fun scale(currency: String): Int = if (currency == "KRW") 0 else 2

    fun scale(market: Market): Int = when (market) {
        Market.DOMESTIC -> 0
        Market.OVERSEAS -> 2
        Market.CRYPTO -> CryptoTrading.SCALE
    }

    fun up(amount: BigDecimal, currency: String): BigDecimal = amount.setScale(scale(currency), RoundingMode.UP)

    fun down(amount: BigDecimal, currency: String): BigDecimal = amount.setScale(scale(currency), RoundingMode.DOWN)
}

/**
 * Commission and sell tax as fractions (settings, 09 14장·B5; coins C-5: 0.05% both sides, no tax). A fee is charged on
 * both sides, the tax on sells only. Rounded down to the account's money unit: [amountScale] when set (the coin account,
 * 8 decimals), otherwise the currency unit (원 미만·센트 미만 처리는 기획 제안 P-05).
 */
data class FeeSchedule(val commissionRate: BigDecimal, val sellTaxRate: BigDecimal, val amountScale: Int? = null) {
    private fun scale(currency: String) = amountScale ?: Money.scale(currency)

    fun fee(amount: BigDecimal, currency: String): BigDecimal = (amount * commissionRate).setScale(scale(currency), RoundingMode.DOWN)

    fun tax(side: Side, amount: BigDecimal, currency: String): BigDecimal =
        if (side == Side.SELL) (amount * sellTaxRate).setScale(scale(currency), RoundingMode.DOWN) else BigDecimal.ZERO.setScale(scale(currency))

    /** What a buy must hold at acceptance: price × quantity (+ buffer for market orders) + commission (09 8장 3번). */
    fun buyHold(price: BigDecimal, quantity: BigDecimal, bufferRate: BigDecimal, currency: String): BigDecimal =
        amountHold(price * quantity * (BigDecimal.ONE + bufferRate), currency)

    /** A KRW amount to spend plus its commission, rounded up (C-2 market buy, 기획 1-6: Upbit locks the fee too). */
    fun amountHold(amount: BigDecimal, currency: String): BigDecimal {
        val gross = amount.setScale(scale(currency), RoundingMode.UP)
        return gross + (gross * commissionRate).setScale(scale(currency), RoundingMode.UP)
    }
}

/**
 * A crypto market buy by amount (19-d C-2, 기획 1-3, Upbit FAQ): quantity = amount ÷ price cut at 8 decimals, the fill
 * amount = quantity × price cut at 8 decimals; what is left of the amount stays in the account. Null when the amount
 * buys nothing at this price.
 */
object AmountFill {
    fun quantity(amount: BigDecimal, price: BigDecimal): BigDecimal? =
        amount.divide(price, CryptoTrading.SCALE, RoundingMode.DOWN).takeIf { it.signum() > 0 }

    fun value(quantity: BigDecimal, price: BigDecimal): BigDecimal = (quantity * price).setScale(CryptoTrading.SCALE, RoundingMode.DOWN)
}
