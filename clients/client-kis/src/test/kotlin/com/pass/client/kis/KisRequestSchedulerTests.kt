package com.pass.client.kis

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class KisRequestSchedulerTests {
    @Test
    fun `consecutive exchange requests wait and idle time counts toward the interval`() {
        var now = 0L
        val waits = mutableListOf<Long>()
        val pacer = KisRequestScheduler(nanoTime = { now }) { millis ->
            waits += millis
            now += millis * 1_000_000
        }
        val starts = mutableListOf<Long>()
        pacer.execute { starts += now }
        now += 200_000_000
        pacer.execute { starts += now }
        pacer.execute { starts += now }
        now += 1_200_000_000
        pacer.execute { starts += now }
        assertEquals(listOf(800L, 1000L), waits)
        assertEquals(listOf(0L, 1_000_000_000L, 2_000_000_000L, 3_200_000_000L), starts)
    }

    @Test
    fun `failed requests still reserve the interval before another caller`() {
        var now = 0L
        val waits = mutableListOf<Long>()
        val pacer = KisRequestScheduler(nanoTime = { now }) { millis ->
            waits += millis
            now += millis * 1_000_000
        }
        assertThrows<IllegalStateException> { pacer.execute { error("fake transport failure") } }
        assertEquals("next result", pacer.execute { "next result" })
        assertEquals(listOf(1000L), waits)
    }
}
