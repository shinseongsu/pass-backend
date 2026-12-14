package com.pass.strategy.application

import com.pass.contracts.event.CorporateActionSchedulePayload
import com.pass.core.Market
import com.pass.strategy.application.port.PriceJumpStore
import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.PriceJumpDay
import com.pass.strategy.domain.StopReasons
import com.pass.strategy.domain.Strategy
import com.pass.strategy.domain.StrategyState
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.stereotype.Component

/**
 * 권리락일 처리 (07 A7, 17단계 기본안). A split or reverse split changes every price of the symbol from its first new-price
 * day ([PriceJumpDay.jumpOn]) on:
 * - price conditions made before that day hold old prices, so they are finished (`CORPORATE_ACTION`, not turned on again —
 *   the user makes a new one with new prices). Until the settling job has run they do not fire on that day.
 * - rule strategies rest that whole day (`SKIP(CORPORATE_ACTION)`) and their bars of the symbol are dropped, so moving
 *   averages start again from new prices.
 * - regular buys are not touched (an amount buys fewer or more shares at the new price).
 * A cash dividend's 배당락일 (exDate) only pauses price conditions made before it, that day (사용자 결정 07 E-7: "현금배당
 * 배당락일에도 절대 가격 조건주문을 그날 멈춘다"); they go on the next day. Rules and regular buys are not touched.
 */
@Component
class PriceJumpDays(
    private val days: PriceJumpStore,
    private val strategies: StrategyStore,
    private val log: StrategyLog,
    private val clock: Clock,
) {
    /** (market, symbol) → jump day, for the days around today; refreshed with the strategies. */
    @Volatile private var near: Map<Pair<Market, String>, List<PriceJumpDay>> = emptyMap()

    /** One `corporate-action.schedule` event ([version] = aggregateVersion). */
    fun onSchedule(payload: CorporateActionSchedulePayload, version: Long) {
        val dividend = payload.actionType == DIVIDEND
        if (!payload.priceJumpExpected && !dividend) return
        val market = runCatching { Market.valueOf(payload.market) }.getOrNull() ?: return
        val day = (if (dividend) payload.exDate else payload.effectiveDate ?: payload.exDate) ?: run {
            log.warn("strategy.price-jump.no-date", "actionId" to payload.actionId, "symbol" to payload.symbol)
            return
        }
        val canceled = payload.status == "CANCELED"
        val stored = days.find(payload.actionId)
        if (stored == null) days.save(PriceJumpDay(payload.actionId, market, payload.symbol, payload.actionType, day, canceled, version))
        else if (stored.update(payload.actionType, day, canceled, version)) days.save(stored)
        else return
        log.info("strategy.price-jump.saved", "actionId" to payload.actionId, "symbol" to payload.symbol, "jumpOn" to day,
            "canceled" to canceled, "version" to version)
        refresh()
    }

    fun refresh() {
        val today = LocalDate.now(clock)
        near = days.between(today.minusDays(2), today.plusDays(2)).groupBy { it.market to it.symbol }
    }

    /** The split type when today (market date) is the symbol's first new-price day, else null (rules rest that day). */
    fun today(market: Market, symbol: String, now: Instant): String? =
        near[market to symbol]?.firstOrNull { it.actionType != DIVIDEND && it.jumpOn == market.dateOf(now) }?.actionType

    /**
     * Why a price condition made before today's split or 배당락일 does not fire today (the action type), else null. After a
     * split the settling job finishes it; after a dividend it goes on tomorrow.
     */
    fun holding(strategy: Strategy, now: Instant): String? =
        near[strategy.market to strategy.symbol]?.firstOrNull { it.jumpOn == strategy.market.dateOf(now) && strategy.createdAt.isBefore(it.startsAt) }
            ?.actionType

    fun holds(strategy: Strategy, now: Instant): Boolean = holding(strategy, now) != null

    /** Every minute: finish the old price conditions of each reached jump day, once. */
    fun settleDue(): Int {
        val now = clock.instant()
        var finished = 0
        days.unsettled(LocalDate.now(clock).plusDays(1)).filter { !it.jumpOn.isAfter(it.market.dateOf(now)) }.forEach { day ->
            if (day.actionType != DIVIDEND) strategies.openPriceConditions(day.market, day.symbol)
                .filter { it.state == StrategyState.ACTIVE && it.createdAt.isBefore(day.startsAt) }
                .forEach { if (finish(it, day)) finished++ }
            day.settle(now)
            days.save(day)
            log.info("strategy.price-jump.settled", "actionId" to day.actionId, "symbol" to day.symbol, "jumpOn" to day.jumpOn, "finished" to finished)
        }
        return finished
    }

    private fun finish(strategy: Strategy, day: PriceJumpDay): Boolean = try {
        strategy.finish(StopReasons.CORPORATE_ACTION, day.actionType)
        strategies.save(strategy)
        log.warn("strategy.stopped", "strategyId" to strategy.id, "userId" to strategy.userId, "reason" to StopReasons.CORPORATE_ACTION,
            "actionId" to day.actionId)
        true
    } catch (_: ObjectOptimisticLockingFailureException) {
        false // it fired or changed in the same moment: its own result stands
    }

    private companion object {
        const val DIVIDEND = "CASH_DIVIDEND"
    }
}
