package com.pass.instrument.presentation

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** `pnpm instrument:command set-fx`: the options are read before anything is saved (실제 실행 2026-12-13, US orders had no rate). */
class FxInputTest {
    @Test
    fun `a rate and a day are enough, the pair and kind fall back to USDKRW and DAILY_CLOSE`() {
        val input = FxInput.of(null, "2026-12-11", "1470.5", null)
        assertEquals(FxInput("USDKRW", LocalDate.parse("2026-12-11"), "DAILY_CLOSE", BigDecimal("1470.5")), input)
        assertEquals("INTRADAY", FxInput.of("USDKRW", "2026-12-11", "1470", "intraday").kind)
    }

    @Test
    fun `a wrong day or a rate that is not a positive number is refused`() {
        assertFailsWith<IllegalArgumentException> { FxInput.of("USDKRW", "2026/12/11", "1470", null) }
        assertFailsWith<IllegalArgumentException> { FxInput.of("USDKRW", null, "1470", null) }
        assertFailsWith<IllegalArgumentException> { FxInput.of("USDKRW", "2026-12-11", "abc", null) }
        assertFailsWith<IllegalArgumentException> { FxInput.of("USDKRW", "2026-12-11", "0", null) }
    }
}
