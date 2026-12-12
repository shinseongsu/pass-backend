package com.pass.instrument.infrastructure.temporal

import com.pass.instrument.application.PremarketPreparation
import com.pass.instrument.domain.CalendarMarket
import com.pass.support.logging.TraceIds
import com.pass.support.logging.field
import java.time.Clock
import java.time.LocalDate
import org.slf4j.LoggerFactory
import org.slf4j.MDC

/** Activities call the application service; the workflow's trace ID goes into MDC for every log line (01 11.2). */
class PremarketActivitiesImpl(private val preparation: PremarketPreparation, private val clock: Clock) : PremarketActivities {
    private val log = LoggerFactory.getLogger("instrument.premarket")

    override fun today(market: String): String = LocalDate.now(clock.withZone(market(market).zone)).toString()

    override fun checkDay(market: String, tradeDate: String, traceId: String): DayAnswer = traced(traceId, "premarket.day-checked", market) {
        val check = preparation.checkDay(market(market), LocalDate.parse(tradeDate))
        DayAnswer(check.tradingDay, check.calendarFound, check.sessions)
    }

    override fun refreshSearch(traceId: String): Int = traced(traceId, "premarket.search-refreshed", null) { preparation.refreshSearch() }

    private fun market(value: String) = CalendarMarket.of(value) ?: throw IllegalArgumentException("market is DOMESTIC or US")

    private fun <T> traced(traceId: String, event: String, market: String?, block: () -> T): T {
        val id = traceId.takeIf { it.matches(Regex("[0-9a-f]{32}")) } ?: TraceIds.newId()
        MDC.put(TraceIds.MDC_KEY, id)
        try {
            val result = block()
            log.atInfo().field("event", event).field("result", "ok").field("market", market).log(event)
            return result
        } catch (failure: RuntimeException) {
            log.atWarn().field("event", event).field("result", "failed").field("market", market)
                .field("errorClass", failure.javaClass.simpleName).log(event)
            throw failure
        } finally {
            MDC.remove(TraceIds.MDC_KEY)
        }
    }
}
