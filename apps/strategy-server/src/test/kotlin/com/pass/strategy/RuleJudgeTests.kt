package com.pass.strategy

import com.pass.core.Market
import com.pass.core.Side
import com.pass.strategy.application.RunawayGuard
import com.pass.strategy.application.StrategySettings
import com.pass.strategy.domain.ClientOrderIds
import com.pass.strategy.domain.MinuteBars
import com.pass.strategy.domain.RuleCondition
import com.pass.strategy.domain.RuleInputs
import com.pass.strategy.domain.RuleJudge
import com.pass.strategy.domain.Size
import com.pass.strategy.domain.StrategyParams
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 07 A4-1 rules on closed bars, clientOrderId shapes (A6) and the runaway limit (E-10). */
class RuleJudgeTests {
    private fun d(vararg values: Int) = values.map { BigDecimal(it) }
    private fun rule(vararg conditions: RuleCondition) = StrategyParams.Rule(conditions.toList(), Side.BUY, Size(BigDecimal.ONE, null), 60)

    @Test
    fun `bars close when a quote of a later minute comes, and late quotes are ignored`() {
        val bars = MinuteBars(Duration.ofMinutes(1))
        val start = Instant.parse("2026-12-14T00:00:05Z")
        assertFalse(bars.add(BigDecimal(100), start))
        assertFalse(bars.add(BigDecimal(101), start.plusSeconds(30)))
        assertTrue(bars.add(BigDecimal(102), start.plusSeconds(60)))
        assertFalse(bars.add(BigDecimal(99), start.plusSeconds(10)))
        assertEquals(d(101), bars.closes())
    }

    @Test
    fun `a golden cross holds only on the bar where the short average crosses above`() {
        val cross = rule(RuleCondition.MaCross(up = true, shortBars = 2, longBars = 3))
        assertNull(RuleJudge.matches(cross, RuleInputs(d(10, 10, 10), null)))
        // short(2) 10 → 11.5 crosses long(3) 10 → 11.
        assertEquals(false, RuleJudge.matches(cross, RuleInputs(d(10, 10, 10, 10), null)))
        assertEquals(true, RuleJudge.matches(cross, RuleInputs(d(10, 10, 10, 13), null)))
        assertEquals(false, RuleJudge.matches(cross, RuleInputs(d(10, 10, 10, 13, 14), null)))
        val down = rule(RuleCondition.MaCross(up = false, shortBars = 2, longBars = 3))
        assertEquals(true, RuleJudge.matches(down, RuleInputs(d(10, 10, 10, 7), null)))
    }

    @Test
    fun `all conditions must hold together, and a missing day change cannot be judged`() {
        val both = rule(RuleCondition.PriceLevel(above = false, BigDecimal(100)), RuleCondition.ChangeRate(above = false, BigDecimal("-3")))
        assertEquals(true, RuleJudge.matches(both, RuleInputs(d(99), BigDecimal("-3.5"))))
        assertEquals(false, RuleJudge.matches(both, RuleInputs(d(101), BigDecimal("-3.5"))))
        assertEquals(false, RuleJudge.matches(both, RuleInputs(d(99), BigDecimal("-1"))))
        assertNull(RuleJudge.matches(both, RuleInputs(d(99), null)))
    }

    @Test
    fun `client order IDs repeat for the same judgement and fit trade's 64 characters`() {
        val id = "0193a1f2-7c00-7000-8000-000000000011"
        assertEquals("co-$id-1", ClientOrderIds.priceCondition(id, 1))
        assertEquals("rb-$id-20261214", ClientOrderIds.regularBuy(id, LocalDate.of(2026, 12, 14)))
        assertEquals(ClientOrderIds.regularBuy(id, LocalDate.of(2026, 12, 14)), ClientOrderIds.regularBuy(id, LocalDate.of(2026, 12, 14)))
        listOf(ClientOrderIds.priceCondition(id, 5), ClientOrderIds.regularBuy(id, LocalDate.MAX.withYear(9999)), ClientOrderIds.rule(id))
            .forEach { assertTrue(Regex("[A-Za-z0-9:_\\-]{8,64}").matches(it), it) }
        assertEquals(Market.CRYPTO.currency.name, "KRW")
    }

    @Test
    fun `a sixth order signal in a minute stops the strategy, the user's twenty-first is skipped`() {
        val guard = RunawayGuard(StrategySettings())
        val now = Instant.parse("2026-12-14T00:00:00Z")
        repeat(5) { assertEquals(RunawayGuard.Verdict.OK, guard.check("s1", "u1", now)) }
        assertEquals(RunawayGuard.Verdict.STRATEGY_RUNAWAY, guard.check("s1", "u1", now))
        assertEquals(RunawayGuard.Verdict.OK, guard.check("s1", "u1", now.plusSeconds(61)))
        (2..20).forEach { assertEquals(RunawayGuard.Verdict.OK, guard.check("s$it", "u1", now.plusSeconds(61))) }
        assertEquals(RunawayGuard.Verdict.USER_RATE_LIMITED, guard.check("s99", "u1", now.plusSeconds(61)))
    }
}
