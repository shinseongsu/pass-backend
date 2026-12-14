package com.pass.strategy.domain

import java.math.BigDecimal
import java.math.MathContext
import java.time.Duration
import java.time.Instant

/**
 * One symbol's closed bars of [size] (07 A4-1), from live quotes only — kept in memory, at most [keep] closes. A quote in
 * a later bar closes the open one; [add] returns true then, and the rules are judged on the closes. A gap (no quote for a
 * whole bar) simply has no bar: averages count bars that traded.
 */
class MinuteBars(private val size: Duration, private val keep: Int = 240) {
    private val closes = ArrayDeque<BigDecimal>()
    private var openBar: Long? = null
    private var last: BigDecimal? = null

    fun add(price: BigDecimal, at: Instant): Boolean {
        val bar = at.toEpochMilli() / size.toMillis()
        val open = openBar
        if (open != null && bar < open) return false
        val closed = open != null && bar > open && last != null
        if (closed) {
            closes.addLast(last!!)
            if (closes.size > keep) closes.removeFirst()
        }
        openBar = bar
        last = price
        return closed
    }

    fun closes(): List<BigDecimal> = closes.toList()
}

/** What the rules see at a closed bar: the closes so far and the day change of the latest quote. */
data class RuleInputs(val closes: List<BigDecimal>, val changeRate: BigDecimal?)

/** Judges RULE conditions (07 A4-1). Pure: the same closes give the same answer (the 18단계 백테스트 uses this too). */
object RuleJudge {
    /** Null = not enough bars yet; otherwise whether every condition holds at the last close. */
    fun matches(rule: StrategyParams.Rule, inputs: RuleInputs): Boolean? {
        if (inputs.closes.size < rule.barsNeeded.coerceAtLeast(1)) return null
        return rule.conditions.all { holds(it, inputs) ?: return null }
    }

    /** The two averages at the last close (for the signal record). */
    fun averages(rule: StrategyParams.Rule, closes: List<BigDecimal>): Map<String, String> =
        rule.conditions.filterIsInstance<RuleCondition.MaCross>().flatMap { cross ->
            listOfNotNull(average(closes, cross.shortBars, 0)?.let { "ma${cross.shortBars}" to it.toPlainString() },
                average(closes, cross.longBars, 0)?.let { "ma${cross.longBars}" to it.toPlainString() })
        }.toMap()

    private fun holds(condition: RuleCondition, inputs: RuleInputs): Boolean? {
        val closes = inputs.closes
        return when (condition) {
            is RuleCondition.MaCross -> {
                val shortNow = average(closes, condition.shortBars, 0) ?: return null
                val longNow = average(closes, condition.longBars, 0) ?: return null
                val shortBefore = average(closes, condition.shortBars, 1) ?: return null
                val longBefore = average(closes, condition.longBars, 1) ?: return null
                if (condition.up) shortNow > longNow && shortBefore <= longBefore else shortNow < longNow && shortBefore >= longBefore
            }
            is RuleCondition.PriceLevel -> closes.last().let { if (condition.above) it >= condition.price else it <= condition.price }
            is RuleCondition.ChangeRate -> inputs.changeRate?.let { if (condition.above) it >= condition.percent else it <= condition.percent }
        }
    }

    /** Average of [count] closes ending [back] bars before the last one; null when there are not enough. */
    private fun average(closes: List<BigDecimal>, count: Int, back: Int): BigDecimal? {
        val end = closes.size - back
        if (end - count < 0) return null
        return closes.subList(end - count, end).fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(count), MathContext.DECIMAL64)
    }
}

/**
 * When a RULE strategy orders (07 A4-1): only at a judged bar where the conditions moved from "not holding" to "holding"
 * (the first judgement is never an edge), and not within [cooldown minutes] of its last order. The live judge
 * (`ActiveStrategies`) and the 백테스트 (A15-3) both use this, so they decide the same way. Not thread-safe: one per strategy.
 */
class RuleGate {
    private var lastMatched: Boolean? = null
    private var lastOrderAt: Instant? = null

    /** True when an order goes out at [at]; the edge is used up even when the cooldown keeps it from ordering. */
    fun fire(matched: Boolean, at: Instant, cooldownMinutes: Long): Boolean {
        val edge = lastMatched == false && matched
        lastMatched = matched
        if (!edge) return false
        if (lastOrderAt?.plusSeconds(cooldownMinutes * 60)?.isAfter(at) == true) return false
        lastOrderAt = at
        return true
    }

    /** A judgement that may not order (the 백테스트 warm-up bars before the start day): remembered for the next edge. */
    fun see(matched: Boolean) {
        lastMatched = matched
    }
}

/** 전일 대비 등락률 in percent, two decimals half up: the same formula market uses for `market.quote` `changeRate`. */
object ChangeRates {
    fun of(price: BigDecimal, prevClose: BigDecimal?): BigDecimal? = prevClose?.takeIf { it.signum() > 0 }?.let {
        (price - it).multiply(BigDecimal(100)).divide(it, 2, java.math.RoundingMode.HALF_UP)
    }
}

/** clientOrderId rules (07 A6): the same judgement sent again is the same order at trade. All under 64 characters. */
object ClientOrderIds {
    /** T-1: one per attempt (`co-<id>-<n>`, at most 45 characters), so a retried condition is a new order at trade. */
    fun priceCondition(strategyId: String, attempt: Int) = "co-$strategyId-$attempt"

    fun regularBuy(strategyId: String, due: java.time.LocalDate) = "rb-$strategyId-${due.toString().replace("-", "")}"

    fun rule(signalId: String) = "stg-$signalId"
}
