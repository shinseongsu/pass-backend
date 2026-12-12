package com.pass.instrument.application

import com.pass.instrument.domain.CalendarMarket
import com.pass.instrument.domain.DayFlags
import java.io.StringReader
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

class HolidayFileTest {
    private fun read(text: String) = HolidayFile.read(StringReader(text.trimIndent()))

    @Test
    fun `reads domestic and US days with early closes and skips comments`() {
        val result = read("""
            # comment
            market,date,status,note
            DOMESTIC,2027-02-08,CLOSED,"설날, 연휴"

            us,2027-11-26,early_close,
            US,2027-07-05,OPEN,
        """)
        assertThat(result.rejected).isEmpty()
        assertThat(result.entries.map { Triple(it.market, it.date, it.status) }).containsExactly(
            Triple(CalendarMarket.DOMESTIC, LocalDate.of(2027, 2, 8), HolidayStatus.CLOSED),
            Triple(CalendarMarket.US, LocalDate.of(2027, 11, 26), HolidayStatus.EARLY_CLOSE),
            Triple(CalendarMarket.US, LocalDate.of(2027, 7, 5), HolidayStatus.OPEN),
        )
        assertThat(result.entries[0].note).isEqualTo("설날, 연휴")
        assertThat(result.entries[0].flags()).isEqualTo(DayFlags.CLOSED)
        assertThat(result.entries[1].flags().earlyClose).isTrue()
        assertThat(result.entries[1].flags().tradingDay).isTrue()
    }

    @Test
    fun `reports every bad line with its number`() {
        val result = read("""
            market,date,status
            JP,2027-01-01,CLOSED
            DOMESTIC,2027-13-01,CLOSED
            DOMESTIC,2027-01-04,HALF
            DOMESTIC,2027-11-26,EARLY_CLOSE
            US,2027-01-02,OPEN
            US,2027-01-01,CLOSED
            US,2027-01-01,CLOSED
        """)
        assertThat(result.entries).hasSize(1)
        assertThat(result.rejected).hasSize(6)
        assertThat(result.rejected[0]).startsWith("line 2: market")
        assertThat(result.rejected[1]).startsWith("line 3: date")
        assertThat(result.rejected[2]).startsWith("line 4: status")
        assertThat(result.rejected[3]).contains("US only")
        assertThat(result.rejected[4]).contains("weekend")
        assertThat(result.rejected[5]).contains("already on line 7")
    }

    @Test
    fun `a file without the required header is refused`() {
        assertThatThrownBy { read("market,day,status\nUS,2027-01-01,CLOSED") }.hasMessageContaining("header")
        assertThatThrownBy { read("# only comments") }.hasMessageContaining("empty")
    }

    @Test
    fun `the shipped sample file is valid and loads nothing`() {
        val sample = Path.of(System.getProperty("pass.root-dir", "../.."), "infra/seed/holidays-sample.csv")
        val result = Files.newBufferedReader(sample).use { HolidayFile.read(it) }
        assertThat(result.entries).isEmpty()
        assertThat(result.rejected).isEmpty()
    }
}
