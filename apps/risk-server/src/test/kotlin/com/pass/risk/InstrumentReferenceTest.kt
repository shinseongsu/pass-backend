package com.pass.risk

import com.pass.contracts.ContractExamples
import com.pass.contracts.internal.InternalProblem
import com.pass.core.Market
import com.pass.risk.domain.InstrumentFacts
import com.pass.risk.infrastructure.instrument.InstrumentReference
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import tools.jackson.databind.json.JsonMapper

/** instrument answers as risk keeps them: the shared order-rules example, 404 = unknown, and no stale "open" (E-9). */
class InstrumentReferenceTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private var now = Instant.parse("2026-12-09T01:00:00Z")
    private val clock = object : Clock() {
        override fun instant() = now
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
    }
    private var down = false
    private val client = object : InternalClient {
        override val target = "instrument-server"
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T {
            if (down) throw InternalCallFailure(InternalFailureKind.NOT_SENT, target)
            if (path.contains("/999999/")) throw InternalCallFailure(InternalFailureKind.REJECTED, target, 404,
                InternalProblem("about:blank", "Not Found", 404, null, "INSTRUMENT_NOT_FOUND", null, null))
            val body = if (path.endsWith("/order-rules")) ContractExamples.internal("instrument-server", "order-rules")
                else """{"market":"DOMESTIC","tradingDay":true,"session":"REGULAR"}"""
            return mapper.readValue(body, type)
        }
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = error("unused")
    }
    private val reference = InstrumentReference(client, clock)

    @Test
    fun `order rules come from the shared example, an unknown symbol is Unknown, nothing cached and down is Unavailable`() {
        val known = assertIs<InstrumentFacts.Known>(reference.instrument("KRX", "005930"))
        assertEquals(7, known.bands.size)
        assertEquals(InstrumentFacts.Unknown, reference.instrument("KRX", "999999"))
        down = true
        assertIs<InstrumentFacts.Known>(reference.instrument("KRX", "005930"))
        assertEquals(InstrumentFacts.Unavailable, reference.instrument("KRX", "000660"))
    }

    @Test
    fun `an open session answer is not trusted for more than two minutes while instrument is down`() {
        assertEquals(true, reference.sessionOpen(Market.DOMESTIC))
        down = true
        now = now.plusSeconds(60)
        assertEquals(true, reference.sessionOpen(Market.DOMESTIC))
        now = now.plusSeconds(61)
        assertNull(reference.sessionOpen(Market.DOMESTIC))
    }

    @Test
    fun `orders for many made-up symbols do not grow the cache without end (L-25)`() {
        repeat(10_000) { reference.instrument("KRX", "Q${it.toString().padStart(5, '0')}") }
        now = now.plusSeconds(31)
        assertEquals(InstrumentFacts.Unknown, reference.instrument("KRX", "999999"))
        assertEquals(1, reference.cachedCount())
    }

    @Test
    fun `an instrument's answer is used for at most an hour while instrument is down (G-7)`() {
        assertIs<InstrumentFacts.Known>(reference.instrument("KRX", "005930"))
        down = true
        now = now.plusSeconds(3_599)
        assertIs<InstrumentFacts.Known>(reference.instrument("KRX", "005930"))
        now = now.plusSeconds(2)
        assertEquals(InstrumentFacts.Unavailable, reference.instrument("KRX", "005930"))
    }
}
