package com.pass.broker.fake

import com.pass.broker.fake.application.FakeRealtimeFrames
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FakeRealtimeFramesTests {
    @Test
    fun `frames have the spec's column counts and a consistent sign`() {
        val at = Instant.parse("2026-12-09T00:30:00Z")
        (1L..20L).forEach { tick ->
            val trade = FakeRealtimeFrames.trade("005930", at, tick).split('|')
            assertEquals(listOf("0", "H0STCNT0", "001"), trade.take(3))
            val fields = trade[3].split('^')
            assertEquals(47, fields.size)
            assertEquals("093000", fields[1])
            assertEquals("20261209", fields[33])
            val change = fields[4].toBigDecimal()
            assertEquals(when (change.signum()) { 1 -> "2"; 0 -> "3"; else -> "5" }, fields[3])
            assertEquals(63, FakeRealtimeFrames.orderBook("005930", at, tick).split('|')[3].split('^').size)
        }
        assertTrue(FakeRealtimeFrames.trade("005930", at, 1).startsWith("0|H0STCNT0|001|005930^"))
    }
}
