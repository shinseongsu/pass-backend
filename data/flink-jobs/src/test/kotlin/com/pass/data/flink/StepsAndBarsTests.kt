package com.pass.data.flink

import com.pass.data.flink.domain.BarRules
import com.pass.data.flink.domain.MinuteBar
import com.pass.data.flink.domain.OrderEvent
import com.pass.data.flink.domain.OrderSteps
import com.pass.data.flink.domain.Outcome
import com.pass.data.flink.domain.Quote
import com.pass.data.flink.domain.TradingDay
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StepsAndBarsTests {
    private val base = Instant.parse("2026-12-14T01:00:00Z").toEpochMilli()

    private fun quote(price: String, at: Long, visibility: String = "SHARED") =
        Quote("DOMESTIC", "005930", "KIS", "KIS", visibility, BigDecimal(price), BigDecimal.ONE, at, at)

    @Test
    fun `a bar keeps open high low close volume and is shared only when every quote is`() {
        val bar = MinuteBar.of(quote("100", base + 1_000))
        listOf(quote("100", base + 1_000), quote("105.5", base + 2_000), quote("99", base + 3_000, "OWNER_ONLY"), quote("101", base + 4_000))
            .forEach(bar::add)
        assertEquals(listOf("100", "105.5", "99", "101", "4", "OWNER_ONLY"), listOf(bar.open, bar.high, bar.low, bar.close, bar.volume, bar.visibility))
        assertEquals(4, bar.ticks)
        assertEquals(base, bar.start)
    }

    @Test
    fun `a late quote corrects the previous minute for ten seconds only`() {
        val current = MinuteBar.of(quote("1", base + 60_500))
        assertEquals(BarRules.Slot.CURRENT, BarRules.slot(current, quote("1", base + 61_000), base + 61_000))
        assertEquals(BarRules.Slot.NEXT, BarRules.slot(current, quote("1", base + 120_000), base + 120_000))
        assertEquals(BarRules.Slot.PREVIOUS, BarRules.slot(current, quote("1", base + 59_000), base + 65_000))
        assertEquals(BarRules.Slot.TOO_LATE, BarRules.slot(current, quote("1", base + 59_000), base + 75_000))
        assertEquals(BarRules.Slot.NEXT, BarRules.slot(null, quote("1", base), base))
    }

    private fun event(version: Long, status: String, at: Long, rejectKind: String? = null) =
        OrderEvent("o-1", version, "VIRTUAL", "DOMESTIC", "api", status, null, rejectKind, null, base + at)

    @Test
    fun `order steps give the first broker answer once and the accept time`() {
        val steps = OrderSteps()
        assertNull(steps.apply(event(1, "CREATED", 0)))
        assertNull(steps.apply(event(2, "SENDING", 10)))
        val accepted = steps.apply(event(3, "ACCEPTED", 45))
        assertEquals(Outcome.ACCEPTED, accepted?.outcome)
        assertEquals(35L, accepted?.acceptMillis)
        assertNull(steps.apply(event(3, "ACCEPTED", 50)), "an old or repeated version is ignored")
        assertEquals(Outcome.FILLED, steps.apply(event(4, "FILLED", 60))?.outcome)
        assertEquals(base + 60, steps.closedAt)
    }

    @Test
    fun `broker side rejections fail, risk and kill switch refusals do not`() {
        assertEquals(Outcome.FAILED, OrderSteps().apply(event(3, "REJECTED", 5, "NOT_SENT"))?.outcome)
        assertEquals(Outcome.FAILED, OrderSteps().apply(event(3, "REJECTED", 5, "BROKER_REJECTED"))?.outcome)
        assertEquals(Outcome.REFUSED, OrderSteps().apply(event(2, "REJECTED", 5, "RISK_REJECTED"))?.outcome)
        assertEquals(Outcome.REFUSED, OrderSteps().apply(event(2, "REJECTED", 5, "KILL_SWITCH"))?.outcome)
        assertEquals(true, OrderSteps().apply(event(2, "REJECTED", 5, "RISK_UNAVAILABLE"))?.rejected, "a reject of any kind counts for ORDER_REJECT_BURST")
        assertEquals(false, OrderSteps().apply(event(3, "ACCEPTED", 5))?.rejected)
        val unknown = OrderSteps()
        assertEquals(Outcome.UNKNOWN, unknown.apply(event(3, "UNKNOWN", 5))?.outcome)
        assertEquals(true, unknown.everUnknown)
    }

    @Test
    fun `trading days follow the market's own clock`() {
        val lateUs = Instant.parse("2026-12-15T02:30:00Z").toEpochMilli()   // 11:30 in Seoul, 21:30 the day before in New York
        assertEquals(LocalDate.parse("2026-12-14"), TradingDay.of("OVERSEAS", lateUs))
        assertEquals(LocalDate.parse("2026-12-15"), TradingDay.of("DOMESTIC", lateUs))
        assertEquals(LocalDate.parse("2026-12-15"), TradingDay.of("CRYPTO", lateUs))
    }
}
