package com.pass.instrument.infrastructure.temporal

import io.temporal.activity.ActivityInterface
import io.temporal.activity.ActivityMethod
import io.temporal.workflow.WorkflowInterface
import io.temporal.workflow.WorkflowMethod

/** Workflow input (03 9.1): market, trade date (empty = today in the market's time zone), trace ID. No secrets. */
data class PremarketInput(var market: String = "", var tradeDate: String = "", var traceId: String = "")

data class PremarketStep(var step: Int = 0, var name: String = "", var status: String = "", var detail: String? = null)

data class PremarketResult(var market: String = "", var tradeDate: String = "", var tradingDay: Boolean = false,
                           var steps: List<PremarketStep> = emptyList())

data class DayAnswer(var tradingDay: Boolean = false, var calendarFound: Boolean = false, var sessions: Int = 0)

/** 장 시작 전 준비 (03-조회-계좌-종목.md 9.1). Workflow ID `premarket-{market}-{tradeDate}` for runs started by hand. */
@WorkflowInterface
interface PremarketWorkflow {
    @WorkflowMethod
    fun prepare(input: PremarketInput): PremarketResult
}

/** Read-only or idempotent steps only, so they may be retried (03 9.1 "조회 액티비티만 재시도"). */
@ActivityInterface
interface PremarketActivities {
    @ActivityMethod
    fun today(market: String): String

    @ActivityMethod
    fun checkDay(market: String, tradeDate: String, traceId: String): DayAnswer

    @ActivityMethod
    fun refreshSearch(traceId: String): Int
}
