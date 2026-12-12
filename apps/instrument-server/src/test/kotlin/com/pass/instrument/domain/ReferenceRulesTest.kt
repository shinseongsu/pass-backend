package com.pass.instrument.domain

import com.pass.instrument.application.Csv
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class ReferenceRulesTest {
    private fun template(market: String, session: String, zone: String, start: String, end: String, early: String? = null) =
        SessionTemplate(market, session, LocalDate.of(2000, 1, 1), zone, LocalTime.parse(start), LocalTime.parse(end), early?.let(LocalTime::parse))

    private val templates = listOf(
        template("US", "PRE", "America/New_York", "04:00", "09:30"),
        template("US", "REGULAR", "America/New_York", "09:30", "16:00", "13:00"),
        template("DOMESTIC", "REGULAR", "Asia/Seoul", "09:00", "15:30"),
    )

    @Test
    fun `US sessions move by an hour in UTC across the daylight-saving switch, Korea does not`() {
        // 2026: US daylight saving starts on Sunday 8 March.
        val before = SessionSchedule.of(templates, CalendarMarket.US, LocalDate.of(2026, 3, 6), earlyClose = false)
        val after = SessionSchedule.of(templates, CalendarMarket.US, LocalDate.of(2026, 3, 9), earlyClose = false)
        assertThat(before.map { it.session }).containsExactly("PRE", "REGULAR")
        assertThat(before.last().opensAt).isEqualTo(Instant.parse("2026-03-06T14:30:00Z"))
        assertThat(before.last().dst).isFalse()
        assertThat(after.last().opensAt).isEqualTo(Instant.parse("2026-03-09T13:30:00Z"))
        assertThat(after.last().dst).isTrue()

        val korea = SessionSchedule.of(templates, CalendarMarket.DOMESTIC, LocalDate.of(2026, 3, 9), earlyClose = false).single()
        assertThat(korea.opensAt).isEqualTo(Instant.parse("2026-03-09T00:00:00Z"))
        assertThat(korea.closesAt).isEqualTo(Instant.parse("2026-03-09T06:30:00Z"))
    }

    @Test
    fun `an early close ends the regular session at 13 00 New York time`() {
        val day = SessionSchedule.of(templates, CalendarMarket.US, LocalDate.of(2026, 11, 27), earlyClose = true)
        assertThat(day.last().closesAt).isEqualTo(Instant.parse("2026-11-27T18:00:00Z"))
    }

    @Test
    fun `weekends are closed in the generated guess`() {
        assertThat(DayFlags.weekday(LocalDate.of(2026, 12, 12)).tradingDay).isFalse()
        assertThat(DayFlags.weekday(LocalDate.of(2026, 12, 14)).tradingDay).isTrue()
    }

    @Test
    fun `initial consonants are extracted and recognised`() {
        assertThat(Chosung.of("삼성전자")).isEqualTo("ㅅㅅㅈㅈ")
        assertThat(Chosung.of("KODEX 200")).isEqualTo("kodex200")
        assertThat(Chosung.isInitialsOnly("ㅅㅅㅈ")).isTrue()
        assertThat(Chosung.isInitialsOnly("삼성")).isFalse()
        assertThat(Chosung.isInitialsOnly(" ")).isFalse()
    }

    @Test
    fun `tick bands include their lower end and exclude their upper end`() {
        val band = TickSizeRule(1, "KRX", "STOCK", BigDecimal("2000"), BigDecimal("5000"), BigDecimal("5"), LocalDate.of(2023, 1, 25), null, "SEED", 0)
        assertThat(band.contains(BigDecimal("2000"))).isTrue()
        assertThat(band.contains(BigDecimal("4999.99"))).isTrue()
        assertThat(band.contains(BigDecimal("5000"))).isFalse()
        assertThat(band.covers(LocalDate.of(2023, 1, 24))).isFalse()
    }

    @Test
    fun `same content keeps the same hash and bad input is refused`() {
        fun data(name: String = "삼성전자", unit: String = "1") = InstrumentData(Exchange.KRX, "005930", "KR7005930003", name, "Samsung Electronics",
            InstrumentType.STOCK, BigDecimal(unit), BigDecimal(unit), listed = true, tradingHalted = false, delistedOn = null)
        assertThat(data().contentHash).isEqualTo(data(unit = "1.0000").contentHash)
        assertThat(data().contentHash).isNotEqualTo(data(name = "삼성전자우").contentHash)
        val instrument = Instrument(1, "DOMESTIC", "KRX", "005930")
        assertThat(instrument.apply(data(), "FILE", isNew = true)).isTrue()
        assertThat(instrument.apply(data(), "FILE", isNew = false)).isFalse()
        assertThat(instrument.version).isZero()
        assertThat(instrument.apply(data(name = "삼성전자 보통주"), "FILE", isNew = false)).isTrue()
        assertThat(instrument.version).isEqualTo(1)
        assertThatThrownBy { data().copy(symbol = "bad symbol") }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy { data().copy(stdCode = "KR123") }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `csv lines keep commas and quotes inside quoted fields`() {
        val line = "KRX,005930,,\"삼성전자, 보통주\",\"He said \"\"hi\"\"\",STOCK"
        assertThat(Csv.split(line)).containsExactly("KRX", "005930", "", "삼성전자, 보통주", "He said \"hi\"", "STOCK")
    }
}
