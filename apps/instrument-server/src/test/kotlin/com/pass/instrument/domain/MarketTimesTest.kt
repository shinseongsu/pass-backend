package com.pass.instrument.domain

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 결정 A8: close, next open and closing auction start, without a new session kind. Holidays have no sessions. */
class MarketTimesTest {
    private fun kr(session: String, start: String, end: String) =
        SessionTemplate("DOMESTIC", session, LocalDate.parse("2026-09-14"), "Asia/Seoul", LocalTime.parse(start), LocalTime.parse(end), null)

    private fun us(session: String, start: String, end: String, early: String? = null) =
        SessionTemplate("US", session, LocalDate.parse("2000-01-01"), "America/New_York", LocalTime.parse(start), LocalTime.parse(end),
            early?.let(LocalTime::parse))

    private val krTemplates = listOf(kr("PRE_OFF_HOURS", "08:30", "08:40"), kr("REGULAR", "09:00", "15:30"),
        kr("POST_OFF_HOURS", "15:40", "16:00"), kr("AFTER", "16:00", "20:00"))
    private val usTemplates = listOf(us("PRE", "04:00", "09:30"), us("REGULAR", "09:30", "16:00", early = "13:00"), us("AFTER", "16:00", "20:00"))

    private fun days(market: CalendarMarket, templates: List<SessionTemplate>, vararg dates: Pair<String, Boolean>) =
        dates.flatMap { (date, early) ->
            SessionSchedule.of(templates, market, LocalDate.parse(date), early)
                .map { TradingSession(TradingSessionId(market.name, LocalDate.parse(date), it.session), it.opensAt, it.closesAt, it.dst) }
        }

    // 2026-12-10 (Thu), 12-11 (Fri), then 12-14 (Mon) is typed in as a holiday (no sessions) → next open 12-15 (Tue).
    private val krSessions = days(CalendarMarket.DOMESTIC, krTemplates, "2026-12-10" to false, "2026-12-11" to false, "2026-12-15" to false)

    @Test
    fun `KRX regular session gives close at 15 30 and auction from 15 20 with the KST offset`() {
        val t = MarketTimes.of(CalendarMarket.DOMESTIC, Instant.parse("2026-12-10T06:25:00Z"), krSessions, Duration.ofMinutes(10))
        assertThat(t.closesAt.toString()).isEqualTo("2026-12-10T15:30+09:00")
        assertThat(t.closingAuctionStartsAt.toString()).isEqualTo("2026-12-10T15:20+09:00")
        assertThat(t.nextOpenAt.toString()).isEqualTo("2026-12-11T09:00+09:00")
    }

    @Test
    fun `outside the regular session only the next open is set, and a holiday is skipped`() {
        // Friday 16:30 KST: after-market, not REGULAR → no close, no auction; Monday is a holiday → Tuesday 09:00.
        val t = MarketTimes.of(CalendarMarket.DOMESTIC, Instant.parse("2026-12-11T07:30:00Z"), krSessions, Duration.ofMinutes(10))
        assertThat(t.closesAt).isNull()
        assertThat(t.closingAuctionStartsAt).isNull()
        assertThat(t.nextOpenAt.toString()).isEqualTo("2026-12-15T09:00+09:00")
        // Before the bell on a trading day the next open is today.
        val morning = MarketTimes.of(CalendarMarket.DOMESTIC, Instant.parse("2026-12-10T23:50:00Z"), krSessions, Duration.ofMinutes(10))
        assertThat(morning.nextOpenAt.toString()).isEqualTo("2026-12-11T09:00+09:00")
        // Nothing generated ahead → null, not a guess.
        assertThat(MarketTimes.of(CalendarMarket.DOMESTIC, Instant.parse("2026-12-15T07:00:00Z"), krSessions, null).nextOpenAt).isNull()
    }

    @Test
    fun `US uses New York offsets, early closes and no closing auction`() {
        // 2026-11-27 (Fri after Thanksgiving) is an early close at 13:00; 11-30 is a normal Monday. Winter time = -05:00.
        val sessions = days(CalendarMarket.US, usTemplates, "2026-11-27" to true, "2026-11-30" to false)
        val t = MarketTimes.of(CalendarMarket.US, Instant.parse("2026-11-27T16:00:00Z"), sessions, null)
        assertThat(t.closesAt.toString()).isEqualTo("2026-11-27T13:00-05:00")
        assertThat(t.closingAuctionStartsAt).isNull()
        assertThat(t.nextOpenAt.toString()).isEqualTo("2026-11-30T09:30-05:00")
        // Summer time (2026-07-01) → -04:00.
        val summer = days(CalendarMarket.US, usTemplates, "2026-07-01" to false)
        val s = MarketTimes.of(CalendarMarket.US, Instant.parse("2026-07-01T15:00:00Z"), summer, null)
        assertThat(s.closesAt.toString()).isEqualTo("2026-07-01T16:00-04:00")
    }
}
