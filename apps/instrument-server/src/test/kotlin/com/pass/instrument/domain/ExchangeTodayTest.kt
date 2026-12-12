package com.pass.instrument.domain

import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

/** 아키텍처 C-11: rule dates are the exchange's local date, not the UTC date. */
class ExchangeTodayTest {
    @Test
    fun `KRX today is the Seoul date even while UTC is still on the previous day`() {
        // 2026-03-02 08:00 KST = 2026-03-01 23:00 UTC
        val clock = Clock.fixed(Instant.parse("2026-03-01T23:00:00Z"), ZoneOffset.UTC)
        assertThat(Exchange.KRX.today(clock)).isEqualTo(LocalDate.of(2026, 3, 2))
        assertThat(Exchange.NASD.today(clock)).isEqualTo(LocalDate.of(2026, 3, 1))
    }

    @Test
    fun `US exchanges stay on the New York date after UTC midnight`() {
        // 2026-07-01 02:00 UTC = 2026-06-30 22:00 EDT
        val clock = Clock.fixed(Instant.parse("2026-07-01T02:00:00Z"), ZoneOffset.UTC)
        assertThat(Exchange.NYSE.today(clock)).isEqualTo(LocalDate.of(2026, 6, 30))
        assertThat(Exchange.KRX.today(clock)).isEqualTo(LocalDate.of(2026, 7, 1))
    }
}
