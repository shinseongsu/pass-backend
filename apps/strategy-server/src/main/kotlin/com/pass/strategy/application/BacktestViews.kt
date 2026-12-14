package com.pass.strategy.application

import com.pass.strategy.domain.ParamsInput
import java.time.Instant
import java.time.LocalDate

/**
 * `POST /api/v1/strategies/backtests` (07 A15-7): a saved strategy ([strategyId]) or a draft (the create fields), the days
 * and the bar size. Days are the market's own dates; empty = the longest range ending today.
 */
data class NewBacktest(
    val strategyId: String? = null, val kind: String? = null, val environment: String? = null, val symbol: String? = null,
    val exchangeCode: String? = null, val params: ParamsInput? = null, val from: LocalDate? = null, val to: LocalDate? = null,
    val interval: String? = null,
)

/** `pass.strategy.backtest.*` (07 A15-5). */
/** [keepPerUser] is at least [maxPerUserDay], so the day's count is never lowered by trimming; the list shows [listSize]. */
data class BacktestSettings(val maxRunning: Int = 4, val maxOpenPerUser: Int = 1, val maxPerUserDay: Int = 30, val keepPerUser: Int = 30,
                            val listSize: Int = 20)

/** One backtest for its owner. [result] is the A15-7 object once DONE. */
data class BacktestView(
    val id: String, val strategyId: String?, val strategyName: String?, val kind: String, val market: String, val exchange: String,
    val symbol: String, val params: ParamsInput, val interval: String, val from: LocalDate, val to: LocalDate, val status: String,
    val errorCode: String?, val createdAt: Instant, val finishedAt: Instant?, val result: Map<String, Any?>?,
    /** The list's short form of [result]: return, drawdown, final value, fees, orders filled. */
    val summary: Map<String, Any?>? = null,
)

data class BacktestList(val backtests: List<BacktestView>)
