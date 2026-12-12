package com.pass.instrument.infrastructure.temporal

import com.pass.support.logging.field
import io.temporal.client.WorkflowOptions
import io.temporal.client.schedules.Schedule
import io.temporal.client.schedules.ScheduleActionStartWorkflow
import io.temporal.client.schedules.ScheduleAlreadyRunningException
import io.temporal.client.schedules.ScheduleClient
import io.temporal.client.schedules.ScheduleOptions
import io.temporal.client.schedules.ScheduleSpec
import io.temporal.client.WorkflowClient
import io.temporal.client.schedules.ScheduleCalendarSpec
import io.temporal.client.schedules.ScheduleRange
import org.slf4j.LoggerFactory

/**
 * Temporal Schedules for 03 9.1 (사용자 결정): domestic every weekday 07:30 Asia/Seoul, US every weekday 02:00
 * America/New_York (the time zone handles summer time). Holidays are found by step 1, not by the schedule.
 * Creating is idempotent: an existing schedule is left as it is.
 */
class PremarketSchedules(private val client: WorkflowClient, private val properties: TemporalProperties) {
    private val log = LoggerFactory.getLogger("instrument.premarket")

    fun ensure() {
        create("premarket-DOMESTIC", "DOMESTIC", "Asia/Seoul", hour = 7, minute = 30)
        create("premarket-US", "US", "America/New_York", hour = 2, minute = 0)
    }

    private fun create(id: String, market: String, zone: String, hour: Int, minute: Int) {
        val weekdays = ScheduleCalendarSpec.newBuilder().setHour(listOf(ScheduleRange(hour))).setMinutes(listOf(ScheduleRange(minute)))
            .setDayOfWeek(listOf(ScheduleRange(1, 5))).build()
        val action = ScheduleActionStartWorkflow.newBuilder().setWorkflowType(PremarketWorkflow::class.java)
            .setArguments(PremarketInput(market, "", ""))
            .setOptions(WorkflowOptions.newBuilder().setWorkflowId(id).setTaskQueue(properties.taskQueue).build()).build()
        val schedule = Schedule.newBuilder().setAction(action)
            .setSpec(ScheduleSpec.newBuilder().setCalendars(listOf(weekdays)).setTimeZoneName(zone).build()).build()
        val result = try {
            ScheduleClient.newInstance(client.workflowServiceStubs, io.temporal.client.schedules.ScheduleClientOptions.newBuilder()
                .setNamespace(properties.namespace).build()).createSchedule(id, schedule, ScheduleOptions.newBuilder().build())
            "created"
        } catch (_: ScheduleAlreadyRunningException) {
            "exists"
        } catch (failure: RuntimeException) {
            // Temporal not reachable now: the next start-up creates it. Scheduled runs just do not happen meanwhile.
            log.atWarn().field("event", "premarket.schedule.failed").field("result", "failed").field("schedule", id)
                .field("errorClass", failure.javaClass.simpleName).log("premarket.schedule.failed")
            return
        }
        log.atInfo().field("event", "premarket.schedule.ready").field("result", result).field("schedule", id).log("premarket.schedule.ready")
    }
}
