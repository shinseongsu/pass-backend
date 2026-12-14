package com.pass.strategy.application

import com.pass.strategy.domain.ParamsInput
import java.time.Instant
import java.time.LocalDate

/** `POST /api/v1/strategies` (07 A6). */
data class NewStrategy(
    val name: String? = null, val kind: String? = null, val environment: String? = null, val symbol: String? = null,
    val exchangeCode: String? = null, val params: ParamsInput? = null,
)

/** One strategy for its owner's screen (and, with [userId], for operators). */
data class StrategyView(
    val id: String, val name: String, val kind: String, val environment: String, val market: String, val exchange: String,
    val symbol: String, val params: ParamsInput, val enabled: Boolean, val state: String, val stopReason: String?,
    val nextRunOn: LocalDate?, val ordersToday: Int, val createdAt: Instant, val version: Long, val userId: String? = null,
    /** T-1: price-condition attempts that did not go through, the day it may try again, and why the last one did not. */
    val attempt: Int = 0, val retryOn: LocalDate? = null, val lastRejectCode: String? = null,
    /** T-4: LIVE, LIMITED (no quotes: the subscription limit), or null (unknown, off, coins). */
    val quoteState: String? = null,
    /** 07 A7: resting today because of this action — a rule on a split day (SPLIT, REVERSE_SPLIT), a price condition also on 배당락일 (CASH_DIVIDEND). */
    val restingFor: String? = null,
)

data class StrategyList(val strategies: List<StrategyView>, val killSwitchOn: Boolean, val maxPerUser: Int)

/** One judgement in the run history. [inputs] are the quote and indicators used, never account data. */
data class RunView(
    val id: String, val strategyId: String, val strategyName: String?, val kind: String, val reason: String, val inputs: Map<String, Any?>,
    val clientOrderId: String?, val orderId: String?, val orderResult: String?, val rejectCode: String?, val createdAt: Instant,
    val userId: String? = null,
)

data class RunList(val runs: List<RunView>)

/** A checked strategy that is not saved: kind, `*-virtual` environment, (exchange, symbol), settings. */
data class Draft(val kind: com.pass.strategy.domain.StrategyKind, val environment: com.pass.core.InvestEnvironment,
                 val place: Pair<String, String>, val params: com.pass.strategy.domain.StrategyParams)
