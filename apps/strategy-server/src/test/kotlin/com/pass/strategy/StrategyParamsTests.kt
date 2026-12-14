package com.pass.strategy

import com.pass.core.Market
import com.pass.strategy.domain.ConditionInput
import com.pass.strategy.domain.InvalidStrategy
import com.pass.strategy.domain.ParamsInput
import com.pass.strategy.domain.RegularBuySchedule
import com.pass.strategy.domain.StrategyKind
import com.pass.strategy.domain.StrategyParams
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 07 A4-1: per-kind checks, market decimals, the crypto amount rule and the regular-buy calendar. */
class StrategyParamsTests {
    private val condition = ParamsInput(trigger = "PRICE_LTE", triggerPrice = "70000", side = "BUY", orderType = "MARKET", quantity = "2")

    @Test
    fun `a price condition fires at its boundary and only on its side`() {
        val params = StrategyParams.of(StrategyKind.PRICE_CONDITION, Market.DOMESTIC, condition) as StrategyParams.PriceCondition
        assertTrue(params.hit(BigDecimal("70000")))
        assertTrue(params.hit(BigDecimal("69900")))
        assertFalse(params.hit(BigDecimal("70100")))
        val above = StrategyParams.of(StrategyKind.PRICE_CONDITION, Market.DOMESTIC, condition.copy(trigger = "PRICE_GTE")) as StrategyParams.PriceCondition
        assertTrue(above.hit(BigDecimal("70000")))
        assertFalse(above.hit(BigDecimal("69999")))
    }

    @Test
    fun `wrong numbers, sides and order shapes are refused with a sentence`() {
        fun bad(market: Market, input: ParamsInput) = assertFailsWith<InvalidStrategy> { StrategyParams.of(StrategyKind.PRICE_CONDITION, market, input) }
        bad(Market.DOMESTIC, condition.copy(quantity = "1.5"))
        bad(Market.DOMESTIC, condition.copy(triggerPrice = "-1"))
        bad(Market.DOMESTIC, condition.copy(side = "HOLD"))
        bad(Market.DOMESTIC, condition.copy(orderType = "LIMIT"))
        bad(Market.DOMESTIC, condition.copy(orderPrice = "70000"))
        bad(Market.DOMESTIC, condition.copy(triggerPrice = "1E+30000000"))
        // Coins: a market buy spends an amount (19-d C-2), a quantity up to 8 decimals otherwise.
        bad(Market.CRYPTO, condition.copy(triggerPrice = "60000000", quantity = "0.001"))
        val coin = StrategyParams.of(StrategyKind.PRICE_CONDITION, Market.CRYPTO,
            condition.copy(triggerPrice = "60000000", quantity = null, amount = "10000")) as StrategyParams.PriceCondition
        assertEquals(BigDecimal("10000"), coin.size.amount)
        val sell = StrategyParams.of(StrategyKind.PRICE_CONDITION, Market.CRYPTO,
            condition.copy(side = "SELL", triggerPrice = "60000000", quantity = "0.00012345")) as StrategyParams.PriceCondition
        assertEquals(BigDecimal("0.00012345"), sell.size.quantity)
    }

    @Test
    fun `rules take one to four conditions and averages with the short one shorter`() {
        val rule = ParamsInput(side = "BUY", quantity = "1", conditions = listOf(ConditionInput("MA_CROSS_UP", 5, 20)))
        val params = StrategyParams.of(StrategyKind.RULE, Market.DOMESTIC, rule) as StrategyParams.Rule
        assertEquals(21, params.barsNeeded)
        assertEquals(60, params.cooldownMinutes)
        assertFailsWith<InvalidStrategy> { StrategyParams.of(StrategyKind.RULE, Market.DOMESTIC, rule.copy(conditions = listOf(ConditionInput("MA_CROSS_UP", 20, 5)))) }
        assertFailsWith<InvalidStrategy> { StrategyParams.of(StrategyKind.RULE, Market.DOMESTIC, rule.copy(conditions = emptyList())) }
        assertFailsWith<InvalidStrategy> { StrategyParams.of(StrategyKind.RULE, Market.DOMESTIC, rule.copy(cooldownMinutes = 1)) }
        assertFailsWith<InvalidStrategy> { StrategyParams.of(StrategyKind.RULE, Market.DOMESTIC, rule.copy(conditions = listOf(ConditionInput("CHANGE_RATE_ABOVE", percent = "101")))) }
    }

    @Test
    fun `regular buys are due on their day and a closed day waits for the next one`() {
        val friday = LocalDate.of(2026, 12, 11)
        assertEquals(friday, RegularBuySchedule.Daily.nextOn(friday))
        assertEquals(LocalDate.of(2026, 12, 14), RegularBuySchedule.Weekly(DayOfWeek.MONDAY).nextOn(friday))
        assertEquals(friday, RegularBuySchedule.Weekly(DayOfWeek.FRIDAY).nextOn(friday))
        assertEquals(LocalDate.of(2027, 1, 10), RegularBuySchedule.Monthly(10).nextOn(friday))
        assertEquals(LocalDate.of(2026, 12, 28), RegularBuySchedule.Monthly(28).nextOn(friday))
        assertFailsWith<InvalidStrategy> { RegularBuySchedule.of("MONTHLY", null, 31) }
        assertFailsWith<InvalidStrategy> { RegularBuySchedule.of("WEEKLY", "SAT", null) }
        assertEquals(RegularBuySchedule.Weekly(DayOfWeek.WEDNESDAY), RegularBuySchedule.of("WEEKLY", "WED", null))
    }
}
