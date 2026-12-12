package com.pass.market

import com.pass.contracts.ContractExamples
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.market.domain.FeedHealthBook
import com.pass.market.domain.FeedState
import com.pass.market.presentation.MarketHealthController
import com.pass.support.kafka.EventReader
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper

/** 결정 B9: the whole-feed banner. Status words and times only; a quiet broker turns UNKNOWN, then the banner says DOWN. */
class FeedHealthTests {
    private val t0 = Instant.parse("2026-12-10T01:00:00Z")
    private fun state(component: String, status: String, version: Long, at: Instant = t0, environment: String = "kr-demo") =
        FeedState("KIS", environment, component, status, t0, version, at)

    @Test
    fun `nothing heard is UNKNOWN, all up is UP, a down feed is DOWN, older versions are ignored`() {
        val book = FeedHealthBook(Duration.ofMinutes(3))
        assertEquals("UNKNOWN", book.view(t0).status)
        book.record("KIS:kr-demo:WS_QUOTE", state("WS_QUOTE", "UP", 2))
        book.record("KIS:kr-demo:TOKEN", state("TOKEN", "DOWN", 1))
        assertEquals("UP", book.view(t0).status)
        assertEquals(1, book.view(t0).feeds.size)
        assertEquals("DOMESTIC", book.view(t0).feeds.single().market)
        assertFalse(book.record("KIS:kr-demo:WS_QUOTE", state("WS_QUOTE", "DOWN", 1)))
        assertEquals("UP", book.view(t0).status)
        book.record("KIS:kr-demo:WS_QUOTE", state("WS_QUOTE", "DOWN", 3))
        assertEquals("DOWN", book.view(t0).status)
        book.record("TOSS:us-read:WS_QUOTE", state("WS_QUOTE", "UP", 1, environment = "us-read"))
        assertEquals("DEGRADED", book.view(t0).status)
    }

    @Test
    fun `a broker that stops repeating its state goes UNKNOWN after three minutes and the banner says DOWN`() {
        val book = FeedHealthBook(Duration.ofMinutes(3))
        book.record("KIS:kr-demo:WS_QUOTE", state("WS_QUOTE", "UP", 1))
        assertEquals("UP", book.view(t0.plusSeconds(180)).status)
        val later = book.view(t0.plusSeconds(181))
        assertEquals("UNKNOWN", later.feeds.single().status)
        assertEquals("DOWN", later.status)
        assertEquals("DOWN", later.state)
        assertEquals(t0, later.since)
        assertEquals("OK", FeedHealthBook(Duration.ofMinutes(3)).view(t0).state)
    }

    @Test
    fun `the shared health example is readable and the screen body carries no reason or upstream`() {
        val read = EventReader(JsonMapper.builder().findAndAddModules().build())
            .read(ContractExamples.event("broker.health.changed", 1), "broker.health")
        val p = read.envelope.payload as BrokerHealthPayload
        val book = FeedHealthBook(Duration.ofMinutes(3))
        book.record(read.envelope.aggregateId, FeedState(p.broker, p.environment, p.component, p.status, p.since, read.envelope.aggregateVersion, t0))
        val clock = Clock.fixed(t0, ZoneOffset.UTC)
        val response = MockMvcBuilders.standaloneSetup(MarketHealthController(book, clock)).build()
            .perform(get("/api/v1/market/health")).andReturn().response
        assertEquals(200, response.status)
        assertEquals("no-store", response.getHeader("Cache-Control"))
        val json = JsonMapper.builder().findAndAddModules().build().readTree(response.contentAsString)
        assertEquals(setOf("state", "since", "status", "checkedAt", "feeds"), json.propertyNames().toSet())
        assertEquals("OK", json.get("state").asString())
        if (json.get("feeds").size() > 0) {
            assertEquals(setOf("market", "broker", "component", "status", "since"), json.get("feeds").get(0).propertyNames().toSet())
        }
        assertFalse(response.contentAsString.contains("reason"))
        assertFalse(response.contentAsString.contains("upstream"))
    }
}
