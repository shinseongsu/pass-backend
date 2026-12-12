package com.pass.instrument.application

import com.pass.contracts.event.CalendarPayload
import com.pass.instrument.application.port.CalendarStore
import com.pass.instrument.application.port.ReferenceEvents
import com.pass.instrument.domain.CalendarMarket
import com.pass.instrument.domain.DayFlags
import com.pass.instrument.domain.MarketDate
import com.pass.instrument.domain.MarketTimes
import com.pass.instrument.domain.SessionSchedule
import com.pass.instrument.domain.TradingDay
import com.pass.instrument.domain.TradingSession
import com.pass.instrument.domain.TradingSessionId
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Where the market is right now (`/internal/v1/calendar/now`, `/api/v1/calendar/now`). `session` is null outside every
 * session. The three times (결정 A8) are ISO-8601 with the market's offset, null when there is none ([MarketTimes]).
 */
data class MarketNow(
    val market: String,
    val tradeDate: LocalDate,
    val tradingDay: Boolean,
    val session: String?,
    val at: Instant,
    val closesAt: OffsetDateTime?,
    val nextOpenAt: OffsetDateTime?,
    val closingAuctionStartsAt: OffsetDateTime?,
)

/** 마감 동시호가 length per market (`pass.instrument.closing-auction`, KRX 10분). Markets not listed have none. */
data class CalendarSettings(val closingAuction: Map<CalendarMarket, Duration> = emptyMap())

/**
 * Trading days and their UTC sessions (03-조회-계좌-종목.md 4.2). Generated weekday rows fill the gaps; days typed in
 * by hand (holidays, early closes) always win and are never overwritten by generation.
 */
@Service
class CalendarService(
    private val store: CalendarStore,
    private val events: ReferenceEvents,
    private val clock: Clock,
    private val settings: CalendarSettings,
) {
    /** Hand entry (`PUT /internal/v1/admin/calendar/{market}/{date}`). */
    @Transactional
    fun set(market: CalendarMarket, date: LocalDate, flags: DayFlags): CalendarPayload = write(market, date, flags, MANUAL, overwrite = true).first

    /**
     * Holiday file (`import-holidays`). All lines in one transaction: a calendar half loaded is worse than none.
     * File rows win over generated ones and over earlier file or hand rows. Returns how many days changed.
     */
    @Transactional
    fun importDays(entries: List<HolidayEntry>): Int =
        entries.count { write(it.market, it.date, it.flags(), FILE, overwrite = true).second }

    /** Fills missing days of [year] with the weekday guess. Returns how many days were added. */
    @Transactional
    fun generate(market: CalendarMarket, year: Int): Int {
        val existing = store.days(market.name, LocalDate.of(year, 1, 1), LocalDate.of(year, 12, 31)).map { it.id.tradeDate }.toSet()
        var added = 0
        var date = LocalDate.of(year, 1, 1)
        while (date.year == year) {
            if (date !in existing) {
                write(market, date, DayFlags.weekday(date), GENERATED, overwrite = false)
                added++
            }
            date = date.plusDays(1)
        }
        return added
    }

    @Transactional(readOnly = true)
    fun range(market: CalendarMarket, from: LocalDate, to: LocalDate): List<Pair<TradingDay, CalendarPayload>> {
        if (to.isBefore(from) || from.plusDays(MAX_DAYS).isBefore(to)) {
            throw ReferenceFailure(400, "RANGE_INVALID", "기간은 ${MAX_DAYS}일 이내로 정해 주세요.")
        }
        val sessions = store.sessions(market.name, from, to).groupBy { it.id.tradeDate }
        return store.days(market.name, from, to).map { it to it.payload(sessions[it.id.tradeDate].orEmpty()) }
    }

    @Transactional(readOnly = true)
    fun now(market: CalendarMarket): MarketNow {
        val at = clock.instant()
        val today = at.atZone(market.zone).toLocalDate()
        val day = store.day(market.name, today)
        // US sessions can start the evening before in UTC terms, so look at yesterday; ahead far enough for long holidays.
        val sessions = store.sessions(market.name, today.minusDays(1), today.plusDays(LOOK_AHEAD_DAYS))
        val current = sessions.firstOrNull { !at.isBefore(it.opensAt) && at.isBefore(it.closesAt) }
        val times = MarketTimes.of(market, at, sessions, settings.closingAuction[market])
        return MarketNow(market.name, today, day?.tradingDay == true, current?.id?.session, at, times.closesAt, times.nextOpenAt,
            times.closingAuctionStartsAt)
    }

    /** Returns the day as published and whether it changed. */
    private fun write(market: CalendarMarket, date: LocalDate, flags: DayFlags, source: String, overwrite: Boolean): Pair<CalendarPayload, Boolean> {
        val found = store.day(market.name, date)
        val day = found ?: TradingDay(MarketDate(market.name, date))
        if (found != null && !overwrite) return day.payload(store.sessions(market.name, date, date)) to false
        val changed = day.set(flags, source, isNew = found == null)
        val sessions = if (flags.tradingDay) {
            SessionSchedule.of(store.templates(market.name), market, date, flags.earlyClose)
                .map { TradingSession(TradingSessionId(market.name, date, it.session), it.opensAt, it.closesAt, it.dst) }
        } else emptyList()
        if (!changed) return day.payload(store.sessions(market.name, date, date)) to false
        store.save(day)
        store.replaceSessions(market.name, date, sessions)
        val payload = day.payload(sessions)
        events.calendar(payload, day.version)
        return payload to true
    }

    private companion object {
        const val MANUAL = "MANUAL"
        const val FILE = "FILE"
        const val GENERATED = "WEEKDAY"
        const val MAX_DAYS = 400L
        /** Longest run of closed days to look past for the next open (설·추석 + weekend, with margin). */
        const val LOOK_AHEAD_DAYS = 14L
    }

    /** 19-d C-3: coins trade around the clock. Today is the Seoul date (C-7); there is no close, next open or auction. */
    fun continuousNow(): MarketNow {
        val now = clock.instant()
        return MarketNow("CRYPTO", now.atZone(java.time.ZoneId.of("Asia/Seoul")).toLocalDate(), true, "CONTINUOUS", now, null, null, null)
    }
}
