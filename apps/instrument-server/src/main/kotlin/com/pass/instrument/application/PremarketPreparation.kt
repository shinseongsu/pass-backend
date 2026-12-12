package com.pass.instrument.application

import com.pass.instrument.application.port.CalendarStore
import com.pass.instrument.domain.CalendarMarket
import java.time.LocalDate
import org.springframework.stereotype.Service

/** One step of the pre-market preparation (03-조회-계좌-종목.md 9.1) and what happened. */
data class PrepStep(val step: Int, val name: String, val status: String, val detail: String? = null) {
    companion object {
        const val DONE = "DONE"
        const val SKIPPED = "SKIPPED"
        const val NOT_BUILT = "NOT_BUILT"
    }
}

data class DayCheck(val tradingDay: Boolean, val calendarFound: Boolean, val sessions: Int)

/**
 * The instrument-side work of the pre-market workflow (03 9.1 steps 1–3 and 7), each safe to run again. The workflow
 * itself (order, retries, the steps other servers own) lives in infrastructure/temporal.
 */
@Service
class PremarketPreparation(
    private val store: CalendarStore,
    private val calendar: CalendarService,
    private val instruments: InstrumentService,
) {
    /** Steps 1 and 3: the day's row and sessions; a missing year is generated from the weekday rule first. */
    fun checkDay(market: CalendarMarket, date: LocalDate): DayCheck {
        var day = store.day(market.name, date)
        if (day == null) {
            calendar.generate(market, date.year)
            day = store.day(market.name, date)
        }
        val sessions = store.sessions(market.name, date, date).size
        return DayCheck(day?.tradingDay == true, day != null, sessions)
    }

    /** Step 7: rebuild the search index from MySQL. A failure only makes search fall back to MySQL (03 9.1). */
    fun refreshSearch(): Int = instruments.reindex()
}

/** Starts a preparation run by hand (03 9.1); the scheduled runs start in Temporal itself. Returns the workflow ID. */
fun interface PremarketRuns {
    fun start(market: CalendarMarket, date: LocalDate): String
}
