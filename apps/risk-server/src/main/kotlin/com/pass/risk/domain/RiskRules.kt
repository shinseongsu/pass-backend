package com.pass.risk.domain

import com.pass.contracts.internal.risk.RiskRejectCodes as Code
import com.pass.core.InvestEnvironment
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.time.Duration
import java.time.Instant

/**
 * Limits for one check (05 6-7 한도 키). Defaults are settings (임시값, 기획 제안 P-09 검토 대기); `risk_limit` rows for
 * GLOBAL, MARKET:<market> or USER:<userId> override them, the narrowest scope winning.
 */
data class RiskLimits(
    val maxOrderAmountKrw: BigDecimal,
    val maxOrderQty: BigDecimal,
    val maxDailyOrderCount: Int,
    val maxDailyBuyAmountKrw: BigDecimal,
    val maxPriceDeviationPct: BigDecimal,
    val quoteMaxAgeSeconds: Long,
    val marketOrderBufferPct: BigDecimal,
    /** 13번: this many identical orders (account, symbol, side, quantity) in the window already → the next is refused. */
    val abnormalRepeatCount: Int = 5,
    val abnormalRepeatWindowSeconds: Long = 60,
    /** 11번: a buy is refused once today's loss reaches this (KRW, positive number). */
    val maxDailyLossKrw: BigDecimal = BigDecimal("300000"),
    /** 12번: one symbol's share of total assets after the buy, percent. */
    val maxPositionWeightPct: BigDecimal = BigDecimal("30"),
    /** 11·12번: an account snapshot older than this cannot judge a buy (05 6-7 "snapshot_max_age_minutes"). */
    val snapshotMaxAgeMinutes: Long = 5,
    /** 19-d: the smallest order value in KRW (coins: Upbit KRW market 5,000원). 0 = no minimum. */
    val minOrderAmountKrw: BigDecimal = BigDecimal.ZERO,
    /** 19-d C-8: refuse only a limit that costs more than the deviation (buy above, sell below); a cheap resting buy is fine. */
    val priceDeviationOneSided: Boolean = false,
) {
    fun with(key: String, value: BigDecimal): RiskLimits = when (key) {
        "max_order_amount" -> copy(maxOrderAmountKrw = value)
        "max_order_qty" -> copy(maxOrderQty = value)
        "max_daily_order_count" -> copy(maxDailyOrderCount = value.toInt())
        "max_daily_buy_amount" -> copy(maxDailyBuyAmountKrw = value)
        "max_price_deviation_pct" -> copy(maxPriceDeviationPct = value)
        "quote_max_age_seconds" -> copy(quoteMaxAgeSeconds = value.toLong())
        "market_order_buffer_pct" -> copy(marketOrderBufferPct = value)
        "abnormal_repeat_count" -> copy(abnormalRepeatCount = value.toInt())
        "abnormal_repeat_window_seconds" -> copy(abnormalRepeatWindowSeconds = value.toLong())
        "max_daily_loss" -> copy(maxDailyLossKrw = value)
        "max_position_weight_pct" -> copy(maxPositionWeightPct = value)
        "snapshot_max_age_minutes" -> copy(snapshotMaxAgeMinutes = value.toLong())
        "min_order_amount" -> copy(minOrderAmountKrw = value)
        else -> this
    }
}

/** The latest quote as risk may use it (04 5.1). Never shown to anyone, so `visibility` is carried but not a reason. */
data class QuoteFacts(val price: BigDecimal, val currency: String, val state: String, val verifiedAt: Instant?)

/**
 * What instrument-server says about the ordered instrument (05 6-7 3번·5번). [Unknown]: instrument answered "no such
 * instrument"; [Unavailable]: instrument did not answer and nothing was cached (05 10장: refuse).
 */
sealed interface InstrumentFacts {
    data class Known(val listed: Boolean, val halted: Boolean, val bands: List<TickStep>) : InstrumentFacts
    data object Unknown : InstrumentFacts
    data object Unavailable : InstrumentFacts
}

/** One tick band: prices in `[from, to)` move by [tick]. */
data class TickStep(val from: BigDecimal, val to: BigDecimal?, val tick: BigDecimal) {
    fun covers(price: BigDecimal) = price >= from && (to == null || price < to)
}

/**
 * account-server's risk-snapshot (03 6.3) in KRW, as risk stored it (`account_snapshot`). [asOf] is when account answered;
 * [stale] = account itself said its copy could not follow broker-virtual. [dailyPnlKrw] null = no base to measure from.
 */
data class AccountFacts(val totalKrw: BigDecimal, val dailyPnlKrw: BigDecimal?, val positionsKrw: Map<String, BigDecimal>,
                        val asOf: Instant, val stale: Boolean)

/** What one order asks for. [orderAmount]: KRW to spend of a crypto market buy (19-d C-2); its [quantity] is 0. */
data class OrderFacts(val environmentId: String, val side: Side, val orderType: OrderType, val quantity: BigDecimal,
                      val price: BigDecimal?, val currency: String, val orderAmount: BigDecimal? = null)

/** Everything the rules look at, gathered before the decision. Null = could not be learned (treated as "no"). */
data class CheckFacts(
    val order: OrderFacts,
    val killSwitchOn: Boolean,
    val sessionOpen: Boolean?,
    val quote: QuoteFacts?,
    /** KRW per one unit of the order currency; 1 for KRW, null when unknown. */
    val fxToKrw: BigDecimal?,
    val usage: UsageFacts,
    val limits: RiskLimits,
    val now: Instant,
    val requireSession: Boolean,
    val instrument: InstrumentFacts,
    /** The account snapshot for 11·12번; null = none could be had (account down and nothing recent stored). */
    val account: AccountFacts? = null,
    val symbol: String = "",
    /** Strategy orders only (`source=strategy:<id>`); null for manual orders. */
    val strategy: StrategyUsage? = null,
)

/**
 * A strategy's own limits (05 6-7 STRATEGY 범위: 1회 금액, 하루 20건, 하루 매수 금액). Settings `pass.risk.strategy-limits`
 * (임시값, the 6-7 table as it is — 사용자 결정 2026-12-13).
 */
data class StrategyLimits(val maxOrderAmountKrw: BigDecimal, val maxDailyOrderCount: Int, val maxDailyBuyAmountKrw: BigDecimal)

/** Today's use of one strategy on this account (`daily_usage` row `STRATEGY:<id>`), with its limits. */
data class StrategyUsage(val limits: StrategyLimits, val orderCount: Int, val buyAmountKrw: BigDecimal)

/** [sameOrdersInWindow]: this account's orders with the same symbol, side and quantity in the repeat window (13번). */
data class UsageFacts(val orderCount: Int, val buyAmountKrw: BigDecimal, val sameOrdersInWindow: Int = 0,
                      /** 12번: this account's buys of the symbol not yet in the snapshot (ACTIVE, or filled after its asOf), KRW. */
                      val pendingBuyKrw: BigDecimal = BigDecimal.ZERO)

/** The rules of 05 6-7 (1~14). Pure: same facts, same answer. First refusal wins. */
object RiskRules {
    private val hundred = BigDecimal(100)

    /** Null = approved. */
    fun refusal(facts: CheckFacts): String? {
        val order = facts.order
        val environment = InvestEnvironment.fromId(order.environmentId)
        // 1. Only virtual environments, never configurable (05 0장).
        if (environment == null || !environment.orderAllowed) return Code.LIVE_ENV_FORBIDDEN
        if (facts.killSwitchOn) return Code.KILL_SWITCH_ON
        // 3. Unknown, delisted or halted instruments (instrument down with nothing cached counts as unknown).
        val instrument = facts.instrument as? InstrumentFacts.Known ?: return Code.INSTRUMENT_UNKNOWN
        if (!instrument.listed) return Code.INSTRUMENT_UNKNOWN
        if (instrument.halted) return Code.INSTRUMENT_HALTED
        if (facts.requireSession && facts.sessionOpen != true) return Code.MARKET_CLOSED
        // 5. A limit price must sit on the tick of its band; no band for the price = cannot check = refuse.
        if (order.orderType == OrderType.LIMIT && !onTick(order.price!!, instrument.bands)) return Code.TICK_SIZE_INVALID
        val quote = facts.quote ?: return Code.QUOTE_UNAVAILABLE
        if (quote.currency != order.currency) return Code.QUOTE_UNAVAILABLE
        if (quote.state != "LIVE" || stale(quote, facts)) return Code.QUOTE_STALE
        if (order.orderType == OrderType.LIMIT && tooFar(order.side, order.price!!, quote.price, facts.limits)) return Code.PRICE_TOO_FAR
        val amount = amountKrw(order, quote.price, facts.fxToKrw, facts.limits) ?: return Code.FX_UNAVAILABLE
        if (tooSmall(order, quote.price, facts)) return Code.ORDER_AMOUNT_TOO_SMALL
        if (amount > facts.limits.maxOrderAmountKrw) return Code.ORDER_AMOUNT_EXCEEDED
        if (order.quantity > facts.limits.maxOrderQty) return Code.ORDER_QTY_EXCEEDED
        if (facts.usage.orderCount + 1 > facts.limits.maxDailyOrderCount) return Code.DAILY_COUNT_EXCEEDED
        if (order.side == Side.BUY && facts.usage.buyAmountKrw + amount > facts.limits.maxDailyBuyAmountKrw) return Code.DAILY_AMOUNT_EXCEEDED
        // 6-7 STRATEGY 줄: the strategy's own limits, on top of the account's (11단계, 아키텍처 F-8).
        facts.strategy?.let { strategy -> strategyRefusal(order, strategy, amount)?.let { return it } }
        // 11·12 (buys only: a sell lowers risk, 05 6-7). No fresh snapshot = no buy; sells go on (사용자 결정, account off the order path).
        if (order.side == Side.BUY) accountRefusal(facts, amount)?.let { return it }
        // 13. The same order again and again in a short time looks like a stuck button or a runaway strategy.
        if (facts.usage.sameOrdersInWindow >= facts.limits.abnormalRepeatCount) return Code.ABNORMAL_REPEAT
        return null
    }

    private fun strategyRefusal(order: OrderFacts, strategy: StrategyUsage, amount: BigDecimal): String? = when {
        amount > strategy.limits.maxOrderAmountKrw -> Code.STRATEGY_ORDER_AMOUNT_EXCEEDED
        strategy.orderCount + 1 > strategy.limits.maxDailyOrderCount -> Code.STRATEGY_DAILY_COUNT_EXCEEDED
        order.side == Side.BUY && strategy.buyAmountKrw + amount > strategy.limits.maxDailyBuyAmountKrw -> Code.STRATEGY_DAILY_AMOUNT_EXCEEDED
        else -> null
    }

    private fun accountRefusal(facts: CheckFacts, amount: BigDecimal): String? {
        val account = facts.account
        if (account == null || account.stale || Duration.between(account.asOf, facts.now).toMinutes() >= facts.limits.snapshotMaxAgeMinutes) {
            return Code.SNAPSHOT_STALE
        }
        if (account.dailyPnlKrw != null && account.dailyPnlKrw <= facts.limits.maxDailyLossKrw.negate()) return Code.DAILY_LOSS_REACHED
        if (account.totalKrw.signum() > 0) {
            val after = (account.positionsKrw[facts.symbol] ?: BigDecimal.ZERO) + facts.usage.pendingBuyKrw + amount
            if (after * hundred > account.totalKrw * facts.limits.maxPositionWeightPct) return Code.CONCENTRATION_EXCEEDED
        }
        return null
    }

    fun onTick(price: BigDecimal, bands: List<TickStep>): Boolean {
        val band = bands.firstOrNull { it.covers(price) } ?: return false
        return band.tick.signum() > 0 && price.remainder(band.tick).signum() == 0
    }

    /**
     * 19-d: the order's own value against the market minimum, without the market-order buffer: limit price × quantity,
     * the amount of a market buy, last × quantity of a market sell (기획 1-2).
     */
    private fun tooSmall(order: OrderFacts, last: BigDecimal, facts: CheckFacts): Boolean {
        val min = facts.limits.minOrderAmountKrw.takeIf { it.signum() > 0 } ?: return false
        val value = order.orderAmount ?: ((order.price ?: last) * order.quantity)
        return value * (facts.fxToKrw ?: return false) < min
    }

    /**
     * Limit: price × quantity; market: last × quantity × (1 + buffer); a market buy by amount (C-2): the amount itself.
     * Converted to KRW. Null when the rate is unknown.
     */
    fun amountKrw(order: OrderFacts, last: BigDecimal, fxToKrw: BigDecimal?, limits: RiskLimits): BigDecimal? {
        val rate = fxToKrw ?: return null
        order.orderAmount?.let { return (it * rate).setScale(4, RoundingMode.UP) }
        val unit = if (order.orderType == OrderType.LIMIT) order.price!! else last * (BigDecimal.ONE + limits.marketOrderBufferPct.divide(hundred, MathContext.DECIMAL64))
        return (unit * order.quantity * rate).setScale(4, RoundingMode.UP)
    }

    private fun stale(quote: QuoteFacts, facts: CheckFacts): Boolean {
        val verified = quote.verifiedAt ?: return true
        return Duration.between(verified, facts.now).seconds > facts.limits.quoteMaxAgeSeconds
    }

    private fun tooFar(side: Side, price: BigDecimal, last: BigDecimal, limits: RiskLimits): Boolean {
        if (last.signum() <= 0) return true
        val signed = (price - last).divide(last, MathContext.DECIMAL64) * hundred
        // C-8: for coins only the costly side counts; a buy below or a sell above the last price may wait in the book.
        val pct = if (!limits.priceDeviationOneSided) signed.abs() else if (side == Side.BUY) signed else signed.negate()
        return pct > limits.maxPriceDeviationPct
    }

    /** Fixed sentences for the screen. No prices or limits in them: the quote may come from a source the user may not see. */
    fun message(code: String): String = when (code) {
        Code.LIVE_ENV_FORBIDDEN -> "가상계좌에서만 주문할 수 있습니다."
        Code.KILL_SWITCH_ON -> "지금은 모든 주문이 멈춰 있습니다(긴급 정지)."
        Code.MARKET_CLOSED -> "정규장 시간이 아닙니다."
        Code.QUOTE_UNAVAILABLE -> "이 종목의 최근 시세가 없어 주문할 수 없습니다."
        Code.QUOTE_STALE -> "이 종목의 시세가 오래되어 주문할 수 없습니다."
        Code.PRICE_TOO_FAR -> "주문 가격이 현재가와 너무 멉니다."
        Code.ORDER_AMOUNT_EXCEEDED -> "한 번에 주문할 수 있는 금액을 넘었습니다."
        Code.ORDER_QTY_EXCEEDED -> "한 번에 주문할 수 있는 수량을 넘었습니다."
        Code.DAILY_COUNT_EXCEEDED -> "오늘 주문할 수 있는 횟수를 넘었습니다."
        Code.DAILY_AMOUNT_EXCEEDED -> "오늘 매수할 수 있는 금액을 넘었습니다."
        Code.FX_UNAVAILABLE -> "환율 정보가 없어 주문할 수 없습니다."
        Code.INSTRUMENT_UNKNOWN -> "주문할 수 있는 종목인지 확인할 수 없습니다."
        Code.INSTRUMENT_HALTED -> "거래가 정지된 종목입니다."
        Code.TICK_SIZE_INVALID -> "주문 가격이 호가 단위에 맞지 않습니다."
        Code.DAILY_LOSS_REACHED -> "오늘 손실 한도에 도달해 매수할 수 없습니다. 매도는 할 수 있습니다."
        Code.CONCENTRATION_EXCEEDED -> "한 종목에 담을 수 있는 비중을 넘습니다."
        Code.SNAPSHOT_STALE -> "계좌 정보를 확인할 수 없어 지금은 매수할 수 없습니다. 매도는 할 수 있습니다."
        Code.ABNORMAL_REPEAT -> "같은 주문이 짧은 시간에 너무 많이 반복되었습니다. 잠시 뒤 다시 시도해 주세요."
        Code.ORDER_AMOUNT_TOO_SMALL -> "최소 주문 금액보다 작습니다."
        Code.STRATEGY_ORDER_AMOUNT_EXCEEDED -> "이 전략이 한 번에 주문할 수 있는 금액을 넘었습니다."
        Code.STRATEGY_DAILY_COUNT_EXCEEDED -> "이 전략이 오늘 주문할 수 있는 횟수를 넘었습니다."
        Code.STRATEGY_DAILY_AMOUNT_EXCEEDED -> "이 전략이 오늘 매수할 수 있는 금액을 넘었습니다."
        else -> "주문 전 검사에서 거부되었습니다."
    }
}
