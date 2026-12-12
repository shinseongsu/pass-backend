package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

class KisApprovalKeyProviderTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val bodies = mutableListOf<Map<String, String>?>()
    private var answer = """{"approval_key":"key-1"}"""
    private val transport = object : KisTransport {
        override fun exchange(environment: InvestEnvironment, endpoint: KisEndpoint, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
            assertEquals(KisEndpoint.APPROVAL, endpoint)
            bodies += body
            return KisReply(mapper.readTree(answer), "")
        }
    }
    private var now = Instant.parse("2026-12-09T00:00:00Z")
    private val clock = object : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }
    private val credentials = KisCredentials("app", "secret", "00000000", "01")

    @Test
    fun `asks with secretkey, reuses the key for 23 hours and then asks again`() {
        val provider = KisApprovalKeyProvider(transport, KisLog(), clock)
        assertEquals("key-1", provider.approvalKey(InvestEnvironment.KR_DEMO, credentials))
        assertEquals(mapOf("grant_type" to "client_credentials", "appkey" to "app", "secretkey" to "secret"), bodies.single())
        now = now.plusSeconds(22 * 3600)
        provider.approvalKey(InvestEnvironment.KR_DEMO, credentials)
        assertEquals(1, bodies.size)
        now = now.plusSeconds(2 * 3600)
        answer = """{"approval_key":"key-2"}"""
        assertEquals("key-2", provider.approvalKey(InvestEnvironment.KR_DEMO, credentials))
        provider.forget()
        provider.approvalKey(InvestEnvironment.KR_DEMO, credentials)
        assertEquals(3, bodies.size)
    }

    @Test
    fun `an empty answer is an authentication failure`() {
        answer = """{"approval_key":""}"""
        val failure = assertThrows<KisFailure> { KisApprovalKeyProvider(transport, KisLog(), clock).approvalKey(InvestEnvironment.KR_DEMO, credentials) }
        assertEquals(KisErrorKind.AUTHENTICATION_FAILED, failure.kind)
    }
}
