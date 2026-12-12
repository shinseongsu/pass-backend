package com.pass.instrument.domain

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 사용자 결정 2026-12-09: KRX single-price (16:00~18:00) ends and the after-market (16:00~20:00) starts on 2026-09-14. */
class KrxAfterMarketTest {
    private fun t(session: String, start: String, end: String, from: String = "2000-01-01", to: String? = null) =
        SessionTemplate("DOMESTIC", session, LocalDate.parse(from), "Asia/Seoul", LocalTime.parse(start), LocalTime.parse(end), null,
            to?.let(LocalDate::parse))

    // Same rows as V2 + V3.
    private val templates = listOf(
        t("PRE_OFF_HOURS", "08:30", "08:40"), t("REGULAR", "09:00", "15:30"), t("POST_OFF_HOURS", "15:40", "16:00"),
        t("SINGLE_PRICE", "16:00", "18:00", to = "2026-09-14"), t("AFTER", "16:00", "20:00", from = "2026-09-14"),
    )

    @Test
    fun `before the switch the single-price session runs, from 14 September the after-market until 20 00`() {
        val before = SessionSchedule.of(templates, CalendarMarket.DOMESTIC, LocalDate.of(2026, 9, 11), earlyClose = false)
        assertThat(before.map { it.session }).containsExactly("PRE_OFF_HOURS", "REGULAR", "POST_OFF_HOURS", "SINGLE_PRICE")
        val after = SessionSchedule.of(templates, CalendarMarket.DOMESTIC, LocalDate.of(2026, 12, 9), earlyClose = false)
        assertThat(after.map { it.session }).containsExactly("PRE_OFF_HOURS", "REGULAR", "POST_OFF_HOURS", "AFTER")
        val am = after.single { it.session == "AFTER" }
        assertThat(am.opensAt).isEqualTo(Instant.parse("2026-12-09T07:00:00Z"))
        assertThat(am.closesAt).isEqualTo(Instant.parse("2026-12-09T11:00:00Z"))
    }
}
