package com.pass.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InvestEnvironmentTests {
    @Test
    fun `existing JSON ids are unchanged`() {
        assertEquals(listOf("kr-live", "us-live", "kr-demo", "us-demo", "kr-virtual", "us-virtual", "crypto-virtual"), InvestEnvironment.entries.map { it.id })
        assertEquals(InvestEnvironment.US_DEMO, InvestEnvironment.fromId("us-demo"))
        assertNull(InvestEnvironment.fromId("KR_DEMO"))
        assertNull(InvestEnvironment.fromId(null))
    }

    @Test
    fun `user orders are allowed only in virtual accounts, broker clients only see paper`() {
        assertEquals(listOf(InvestEnvironment.KR_VIRTUAL, InvestEnvironment.US_VIRTUAL, InvestEnvironment.CRYPTO_VIRTUAL),
            InvestEnvironment.entries.filter { it.orderAllowed })
        assertEquals(listOf(InvestEnvironment.KR_DEMO, InvestEnvironment.US_DEMO), InvestEnvironment.entries.filter { it.brokerPaper })
        assertFalse(InvestEnvironment.entries.any { it.live && (it.orderAllowed || it.brokerPaper) })
        assertEquals(InvestEnvironment.US_VIRTUAL, InvestEnvironment.virtualFor(Market.OVERSEAS))
        assertEquals(InvestEnvironment.CRYPTO_VIRTUAL, InvestEnvironment.virtualFor(Market.CRYPTO))
    }

    @Test
    fun `each market names its own zone and currency, crypto is not read as overseas`() {
        assertEquals("KRW", InvestEnvironment.CRYPTO_VIRTUAL.currency)
        assertFalse(InvestEnvironment.CRYPTO_VIRTUAL.us)
        assertEquals("Asia/Seoul", Market.CRYPTO.zone.id)
        assertTrue(Market.CRYPTO.continuous)
        assertFalse(Market.DOMESTIC.continuous || Market.OVERSEAS.continuous)
        assertEquals(listOf("DOMESTIC", "US", "CRYPTO"), Market.entries.map { it.calendarName })
    }

    @Test
    fun `server names are unique and every server belongs to a tier`() {
        assertEquals(ServerName.entries.size, ServerName.entries.map { it.id }.toSet().size)
        assertEquals(19, ServerName.entries.size)
        assertEquals(ServerName.BROKER_FAKE, ServerName.fromId("broker-fake-server"))
        assertEquals(SystemTier.CORE_LEDGER, ServerName.BROKER_VIRTUAL.tier)
        assertTrue(ServerName.entries.filter { it.id.startsWith("broker-") && it != ServerName.BROKER_VIRTUAL }.all { it.tier == SystemTier.EXTERNAL })
    }
}

class UuidV7Tests {
    @Test
    fun `ids are version 7 and ordered by time`() {
        val first = UuidV7.next(1_000)
        val second = UuidV7.next(2_000)
        assertEquals(7, first.version())
        assertEquals(2, first.variant())
        assertTrue(first.toString() < second.toString())
    }
}
