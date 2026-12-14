package com.pass.strategy.infrastructure.temporal

import io.temporal.activity.ActivityInterface
import io.temporal.activity.ActivityMethod
import io.temporal.activity.ActivityOptions
import io.temporal.common.RetryOptions
import io.temporal.failure.ActivityFailure
import io.temporal.workflow.Workflow
import io.temporal.workflow.WorkflowInterface
import io.temporal.workflow.WorkflowMethod
import java.time.Duration

/** Workflow input (07 A9): the market only. No account, user or secret. */
data class RegularBuyInput(var market: String = "")

data class RegularBuyOutcome(var market: String = "", var results: Map<String, String> = emptyMap())

/**
 * 정기 매수 (07 A9): one Temporal Schedule per market starts this at 장 시작 + 5분 (국내 09:05, 미국 09:35 현지, 코인 09:05
 * 서울). It asks which strategies are due and runs each once; "try again" answers (no fresh quote yet, kill switch) are
 * retried every minute for 30 minutes. The order activity is never retried by Temporal (maximumAttempts 1, 상위 11장).
 */
@WorkflowInterface
interface RegularBuyWorkflow {
    @WorkflowMethod
    fun run(input: RegularBuyInput): RegularBuyOutcome
}

@ActivityInterface
interface RegularBuyActivities {
    /** Due strategy IDs of the market today (read-only, may be retried). */
    @ActivityMethod
    fun due(market: String): List<String>

    /** One strategy's run: ORDERED, SKIPPED, ALREADY, OFF, GONE, NOT_DUE, CLOSED, or NO_QUOTE / KILL_SWITCH (again later). */
    @ActivityMethod
    fun runOne(strategyId: String): String
}

class RegularBuyWorkflowImpl : RegularBuyWorkflow {
    private val reads = Workflow.newActivityStub(RegularBuyActivities::class.java, ActivityOptions.newBuilder()
        .setStartToCloseTimeout(Duration.ofSeconds(30))
        .setRetryOptions(RetryOptions.newBuilder().setInitialInterval(Duration.ofSeconds(2)).setMaximumAttempts(5).build()).build())
    private val orders = Workflow.newActivityStub(RegularBuyActivities::class.java, ActivityOptions.newBuilder()
        .setStartToCloseTimeout(Duration.ofSeconds(30))
        .setRetryOptions(RetryOptions.newBuilder().setMaximumAttempts(1).build()).build())

    override fun run(input: RegularBuyInput): RegularBuyOutcome {
        val results = linkedMapOf<String, String>()
        var pending = reads.due(input.market)
        for (round in 1..ROUNDS) {
            pending = pending.filter { id ->
                val result = try { orders.runOne(id) } catch (_: ActivityFailure) { "FAILED" }
                results[id] = result
                result in AGAIN
            }
            if (pending.isEmpty()) break
            Workflow.sleep(Duration.ofMinutes(1))
        }
        return RegularBuyOutcome(input.market, results)
    }

    private companion object {
        const val ROUNDS = 30
        // T-7: also an unknown session and a full user minute, within the same 30 rounds.
        val AGAIN = setOf("NO_QUOTE", "KILL_SWITCH", "UNKNOWN_SESSION", "RATE_LIMITED")
    }
}
