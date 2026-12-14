package com.pass.data.flink

import com.pass.data.flink.domain.AlertBook
import com.pass.data.flink.domain.AlertState
import com.pass.data.flink.domain.AlertSubject
import com.pass.data.flink.domain.AlertType
import com.pass.data.flink.domain.BurstRule
import com.pass.data.flink.domain.DataAlert
import com.pass.data.flink.domain.Observed
import com.pass.data.flink.domain.OrderEvent
import com.pass.data.flink.domain.Percentiles
import com.pass.data.flink.domain.Window
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AlertRulesTests {
    private val book = AlertBook(AlertType.BROKER_QUALITY_DROP, "flink:broker-quality")
    private val observed = Observed("1", "0.2", "RATIO", 0, 60_000)

    @Test
    fun `a condition that stays true fires once and a resolve needs a firing alert`() {
        val state = AlertState()
        assertNull(book.resolve(state, "k", AlertSubject(), observed, "ok", 1_000))
        val fired = assertNotNull(book.fire(state, "k", AlertSubject(broker = "VIRTUAL"), observed, "bad", 2_000))
        assertEquals(DataAlert.FIRING, fired.state)
        assertEquals(2_000, fired.version)
        assertNull(book.fire(state, "k", AlertSubject(), observed, "bad", 3_000))
        val resolved = assertNotNull(book.resolve(state, "k", AlertSubject(), observed, "ok", 3_000))
        assertEquals(DataAlert.RESOLVED, resolved.state)
        assertEquals(2_000, resolved.firstSeenAt)
    }

    @Test
    fun `versions always grow, also within one millisecond and after a restart with empty state`() {
        val state = AlertState()
        val a = book.fire(state, "k", AlertSubject(), observed, "x", 5_000)!!
        val b = book.resolve(state, "k", AlertSubject(), observed, "x", 5_000)!!
        assertEquals(a.version + 1, b.version)
        // A job submitted again starts with no state; the time-based version is still above everything sent before.
        val again = book.fire(AlertState(), "k", AlertSubject(), observed, "x", 9_000)!!
        assertTrue(again.version > b.version)
    }

    @Test
    fun `keys name the type and the subject and fit the notification column`() {
        assertEquals("BROKER_QUALITY_DROP:VIRTUAL", book.key("VIRTUAL"))
        assertEquals("BROKER_QUALITY_DROP:-", book.key(null))
        assertTrue(book.key("x".repeat(300)).length <= 160)
    }

    @Test
    fun `bursts count unknown orders per broker and created strategy orders per strategy`() {
        fun event(status: String, source: String) = OrderEvent("o", 1, "VIRTUAL", "DOMESTIC", source, status, null, null, null, 0)
        assertEquals("VIRTUAL", BurstRule.UNKNOWN_ORDERS.keyOf(event("UNKNOWN", "api")))
        assertNull(BurstRule.UNKNOWN_ORDERS.keyOf(event("REJECTED", "api")))
        assertEquals("s-1", BurstRule.STRATEGY_ORDERS.keyOf(event("CREATED", "strategy:s-1")))
        assertNull(BurstRule.STRATEGY_ORDERS.keyOf(event("CREATED", "api")))
        assertNull(BurstRule.STRATEGY_ORDERS.keyOf(event("ACCEPTED", "strategy:s-1")))
    }

    @Test
    fun `windows drop old points and rates and percentiles are exact`() {
        val points = listOf(Window.Point(1_000, true), Window.Point(30_000, false), Window.Point(59_000, true))
        assertEquals(2, Window.keep(points, 61_000, 60_000).size)
        assertEquals(2.0 / 3, Window.failureRate(points))
        assertEquals(0.0, Window.failureRate(emptyList()))
        assertEquals(95.0, Percentiles.of((1L..100L).toList(), 0.95))
        assertEquals(7.0, Percentiles.of(listOf(7L), 0.5))
        assertNull(Percentiles.of(emptyList(), 0.95))
    }
}
