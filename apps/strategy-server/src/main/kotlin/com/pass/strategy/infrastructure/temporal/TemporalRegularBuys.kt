package com.pass.strategy.infrastructure.temporal

import com.pass.core.Market
import com.pass.strategy.application.RegularBuyRunner
import com.pass.support.logging.field
import io.temporal.client.WorkflowClient
import io.temporal.client.WorkflowOptions
import io.temporal.client.schedules.Schedule
import io.temporal.client.schedules.ScheduleActionStartWorkflow
import io.temporal.client.schedules.ScheduleAlreadyRunningException
import io.temporal.client.schedules.ScheduleCalendarSpec
import io.temporal.client.schedules.ScheduleClient
import io.temporal.client.schedules.ScheduleClientOptions
import io.temporal.client.schedules.ScheduleOptions
import io.temporal.client.schedules.ScheduleRange
import io.temporal.client.schedules.ScheduleSpec
import org.slf4j.LoggerFactory

/** The activities run inside strategy-server: they call [RegularBuyRunner] (same code as a test or a manual run). */
class RegularBuyActivitiesImpl(private val runner: RegularBuyRunner) : RegularBuyActivities {
    override fun due(market: String): List<String> = runner.due(Market.valueOf(market))

    override fun runOne(strategyId: String): String = runner.runOne(strategyId)
}

/**
 * Temporal Schedules `strategy-regular-buy-<market>` (07 A9): stocks Mon–Fri at 장 시작 + 5분 in the market's time zone
 * (summer time handled by the zone), coins every day 09:05 Seoul. Holidays are found by the run (instrument calendar).
 * Creating is idempotent: an existing schedule is left as it is. Trigger one by hand with
 * `temporal schedule trigger --schedule-id strategy-regular-buy-DOMESTIC --namespace pass`.
 */
class RegularBuySchedules(private val client: WorkflowClient, private val namespace: String, private val taskQueue: String) {
    private val log = LoggerFactory.getLogger("strategy")

    fun ensure() {
        create(Market.DOMESTIC, "Asia/Seoul", 9, 5, weekdays = true)
        create(Market.OVERSEAS, "America/New_York", 9, 35, weekdays = true)
        create(Market.CRYPTO, "Asia/Seoul", 9, 5, weekdays = false)
    }

    private fun create(market: Market, zone: String, hour: Int, minute: Int, weekdays: Boolean) {
        val id = "strategy-regular-buy-${market.name}"
        val calendar = ScheduleCalendarSpec.newBuilder().setHour(listOf(ScheduleRange(hour))).setMinutes(listOf(ScheduleRange(minute)))
            .setDayOfWeek(listOf(if (weekdays) ScheduleRange(1, 5) else ScheduleRange(0, 6))).build()
        val action = ScheduleActionStartWorkflow.newBuilder().setWorkflowType(RegularBuyWorkflow::class.java)
            .setArguments(RegularBuyInput(market.name))
            .setOptions(WorkflowOptions.newBuilder().setWorkflowId(id).setTaskQueue(taskQueue).build()).build()
        val schedule = Schedule.newBuilder().setAction(action)
            .setSpec(ScheduleSpec.newBuilder().setCalendars(listOf(calendar)).setTimeZoneName(zone).build()).build()
        val result = try {
            ScheduleClient.newInstance(client.workflowServiceStubs, ScheduleClientOptions.newBuilder().setNamespace(namespace).build())
                .createSchedule(id, schedule, ScheduleOptions.newBuilder().build())
            "created"
        } catch (_: ScheduleAlreadyRunningException) {
            "exists"
        } catch (failure: RuntimeException) {
            log.atWarn().field("event", "strategy.schedule.failed").field("result", "failed").field("schedule", id)
                .field("errorClass", failure.javaClass.simpleName).log("strategy.schedule.failed")
            return
        }
        log.atInfo().field("event", "strategy.schedule.ready").field("result", result).field("schedule", id).log("strategy.schedule.ready")
    }
}
