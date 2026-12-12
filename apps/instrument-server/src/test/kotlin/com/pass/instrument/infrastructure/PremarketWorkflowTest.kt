package com.pass.instrument.infrastructure

import com.pass.instrument.infrastructure.temporal.DayAnswer
import com.pass.instrument.infrastructure.temporal.PremarketActivities
import com.pass.instrument.infrastructure.temporal.PremarketInput
import com.pass.instrument.infrastructure.temporal.PremarketWorkflow
import com.pass.instrument.infrastructure.temporal.PremarketWorkflowImpl
import io.temporal.client.WorkflowOptions
import io.temporal.testing.TestWorkflowEnvironment
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

/** The 03 9.1 order on Temporal's in-memory test server (no Docker, no real Temporal). */
class PremarketWorkflowTest {
    private val env = TestWorkflowEnvironment.newInstance()
    private var tradingDay = true
    private var searchFails = false
    private val calls = mutableListOf<String>()

    private fun run(input: PremarketInput): com.pass.instrument.infrastructure.temporal.PremarketResult {
        val worker = env.newWorker("q")
        worker.registerWorkflowImplementationTypes(PremarketWorkflowImpl::class.java)
        worker.registerActivitiesImplementations(object : PremarketActivities {
            override fun today(market: String) = "2026-12-09".also { calls += "today" }
            override fun checkDay(market: String, tradeDate: String, traceId: String) =
                DayAnswer(tradingDay, true, 4).also { calls += "checkDay:$market:$tradeDate" }
            override fun refreshSearch(traceId: String): Int {
                calls += "refreshSearch"
                if (searchFails) throw IllegalStateException("down")
                return 12
            }
        })
        env.start()
        return env.workflowClient.newWorkflowStub(PremarketWorkflow::class.java,
            WorkflowOptions.newBuilder().setTaskQueue("q").setWorkflowId("premarket-DOMESTIC-2026-12-09").build()).prepare(input)
    }

    @AfterEach
    fun close() = env.close()

    @Test
    fun `a trading day runs the instrument steps and records the ones other servers own`() {
        val result = run(PremarketInput("DOMESTIC", "", "0af7651916cd43dd8448eb211c80319c"))
        assertThat(calls).containsExactly("today", "checkDay:DOMESTIC:2026-12-09", "refreshSearch")
        assertThat(result.tradingDay).isTrue()
        assertThat(result.steps.map { it.step }).containsExactly(1, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12)
        assertThat(result.steps.first { it.step == 7 }.detail).isEqualTo("count=12")
        assertThat(result.steps.filter { it.status == "NOT_BUILT" }.map { it.step }).containsExactly(4, 5, 6, 8, 9, 10, 11, 12)
    }

    @Test
    fun `a holiday stops after step 2`() {
        tradingDay = false
        val result = run(PremarketInput("US", "2026-12-25", ""))
        assertThat(calls).containsExactly("checkDay:US:2026-12-25")
        assertThat(result.steps.map { it.step }).containsExactly(1, 2)
    }
}
