package com.pass.strategy.domain

import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.Instant

/** A strategy setting the user can fix (400 `INVALID_STRATEGY`), with a plain sentence. */
class InvalidStrategy(message: String) : RuntimeException(message, null, false, false)

/**
 * The `params` JSON as sent and stored (07 A4-1). Every field is optional here; [StrategyParams.of] checks them per kind
 * and market. Amounts are strings so nothing is rounded.
 */
data class ParamsInput(
    val trigger: String? = null, val triggerPrice: String? = null, val side: String? = null, val orderType: String? = null,
    val orderPrice: String? = null, val quantity: String? = null, val amount: String? = null, val expiresAt: String? = null,
    val cycle: String? = null, val dayOfWeek: String? = null, val dayOfMonth: Int? = null,
    val conditions: List<ConditionInput>? = null, val cooldownMinutes: Long? = null,
)

data class ConditionInput(val type: String? = null, val shortBars: Int? = null, val longBars: Int? = null, val price: String? = null,
                          val percent: String? = null)

/** How much one order is: a quantity, or KRW to spend (crypto market buy only, 19-d C-2). */
data class Size(val quantity: BigDecimal?, val amount: BigDecimal?)

sealed interface StrategyParams {
    data class PriceCondition(val above: Boolean, val triggerPrice: BigDecimal, val side: Side, val orderType: OrderType,
                              val orderPrice: BigDecimal?, val size: Size, val expiresAt: Instant?) : StrategyParams {
        fun hit(price: BigDecimal) = if (above) price >= triggerPrice else price <= triggerPrice
    }

    data class RegularBuy(val amount: BigDecimal, val schedule: RegularBuySchedule) : StrategyParams {
        /** Whole shares the amount buys at [price], cut down (사용자 결정 E-11 "수량 = 금액 ÷ 가격, 내림"); 0 = none. Stocks only. */
        fun sharesAt(price: BigDecimal): BigDecimal = amount.divide(price, 0, java.math.RoundingMode.DOWN)
    }

    data class Rule(val conditions: List<RuleCondition>, val side: Side, val size: Size, val cooldownMinutes: Long) : StrategyParams {
        /** Bars needed before the first judgement (the longest average plus the bar before it). */
        val barsNeeded: Int get() = (conditions.filterIsInstance<RuleCondition.MaCross>().maxOfOrNull { it.longBars } ?: 0) + 1
    }

    companion object {
        /** Checks [input] for [kind] in [market]; the first problem is thrown as [InvalidStrategy]. */
        fun of(kind: StrategyKind, market: Market, input: ParamsInput): StrategyParams = when (kind) {
            StrategyKind.PRICE_CONDITION -> priceCondition(market, input)
            StrategyKind.REGULAR_BUY -> RegularBuy(Numbers.positive(input.amount, Numbers.priceScale(market), "회차당 금액"),
                RegularBuySchedule.of(input.cycle, input.dayOfWeek, input.dayOfMonth))
            StrategyKind.RULE -> rule(market, input)
        }

        private fun priceCondition(market: Market, input: ParamsInput): PriceCondition {
            val above = when (input.trigger) { "PRICE_GTE" -> true; "PRICE_LTE" -> false; else -> bad("조건은 '이상' 또는 '이하'를 골라 주세요.") }
            val side = side(input.side)
            val type = OrderType.entries.firstOrNull { it.name == input.orderType } ?: bad("주문 종류(지정가·시장가)를 골라 주세요.")
            val orderPrice = when (type) {
                OrderType.LIMIT -> Numbers.positive(input.orderPrice, Numbers.priceScale(market), "지정가 주문 가격")
                OrderType.MARKET -> if (input.orderPrice.isNullOrBlank()) null else bad("시장가 주문에는 가격을 넣지 않아요.")
            }
            val expires = input.expiresAt?.takeIf { it.isNotBlank() }?.let { runCatching { Instant.parse(it) }.getOrNull() ?: bad("기한 형식이 올바르지 않아요.") }
            return PriceCondition(above, Numbers.positive(input.triggerPrice, Numbers.priceScale(market), "조건 가격"), side, type, orderPrice,
                size(market, side, type, input), expires)
        }

        private fun rule(market: Market, input: ParamsInput): Rule {
            val conditions = input.conditions.orEmpty()
            if (conditions.size !in 1..4) bad("조건은 1~4개까지 넣을 수 있어요.")
            val side = side(input.side)
            val cooldown = input.cooldownMinutes ?: 60
            if (cooldown !in 5..1440) bad("쉬는 시간은 5분~1,440분이에요.")
            return Rule(conditions.map { RuleCondition.of(it, market) }, side, size(market, side, OrderType.MARKET, input), cooldown)
        }

        private fun side(value: String?) = Side.entries.firstOrNull { it.name == value } ?: bad("매수·매도를 골라 주세요.")

        /** Crypto market buys spend an amount; everything else names a quantity (trade's own rule, 05 6-1). */
        private fun size(market: Market, side: Side, type: OrderType, input: ParamsInput): Size =
            if (market == Market.CRYPTO && type == OrderType.MARKET && side == Side.BUY) {
                if (!input.quantity.isNullOrBlank()) bad("코인 시장가 매수는 수량 대신 금액으로 정해요.")
                Size(null, Numbers.positive(input.amount, 8, "주문 금액"))
            } else {
                if (!input.amount.isNullOrBlank()) bad("주문 금액은 코인 시장가 매수에만 넣어요.")
                Size(Numbers.positive(input.quantity, if (market == Market.CRYPTO) 8 else 0, "수량"), null)
            }

        internal fun bad(message: String): Nothing = throw InvalidStrategy(message)
    }
}

/** RULE conditions (07 A4-1). All conditions of a strategy must hold at the same closed bar. */
sealed interface RuleCondition {
    data class MaCross(val up: Boolean, val shortBars: Int, val longBars: Int) : RuleCondition
    data class PriceLevel(val above: Boolean, val price: BigDecimal) : RuleCondition
    data class ChangeRate(val above: Boolean, val percent: BigDecimal) : RuleCondition

    companion object {
        fun of(input: ConditionInput, market: Market): RuleCondition = when (input.type) {
            "MA_CROSS_UP", "MA_CROSS_DOWN" -> {
                val short = input.shortBars ?: 0
                val long = input.longBars ?: 0
                if (short !in 2..60 || long !in 3..120 || short >= long) StrategyParams.bad("이동평균은 짧은 쪽 2~60, 긴 쪽 3~120이고 짧은 쪽이 더 작아야 해요.")
                MaCross(input.type == "MA_CROSS_UP", short, long)
            }
            "PRICE_ABOVE", "PRICE_BELOW" -> PriceLevel(input.type == "PRICE_ABOVE", Numbers.positive(input.price, Numbers.priceScale(market), "기준 가격"))
            "CHANGE_RATE_ABOVE", "CHANGE_RATE_BELOW" -> {
                val percent = input.percent?.toBigDecimalOrNull()?.takeIf { it.abs() <= BigDecimal(100) && it.stripTrailingZeros().scale() <= 2 }
                    ?: StrategyParams.bad("등락률은 -100~100%, 소수 둘째 자리까지예요.")
                ChangeRate(input.type == "CHANGE_RATE_ABOVE", percent)
            }
            else -> StrategyParams.bad("알 수 없는 조건이에요.")
        }
    }
}

/** Positive decimals as entered (never rounded), with the column's 16 integer digits at most (보안 S-16). */
object Numbers {
    fun priceScale(market: Market) = when (market) { Market.DOMESTIC -> 0; Market.OVERSEAS -> 4; Market.CRYPTO -> 8 }

    fun positive(text: String?, scale: Int, what: String): BigDecimal {
        val value = text?.trim()?.toBigDecimalOrNull()?.takeIf { it.precision() - it.scale() <= 16 }?.stripTrailingZeros()
        if (value == null || value.signum() <= 0 || value.scale() > scale) {
            StrategyParams.bad(if (scale == 0) "${what}은(는) 1 이상의 정수예요." else "${what}은(는) 0보다 크고 소수 ${scale}자리까지예요.")
        }
        return if (value.scale() < 0) value.setScale(0) else value
    }
}

internal fun dayOfWeek(value: String?): DayOfWeek? = DayOfWeek.entries.firstOrNull { it.name.startsWith(value ?: "-") && value!!.length == 3 }
