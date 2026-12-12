package com.pass.client.kis

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.pass.core.InvestEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.assertThrows
import org.slf4j.LoggerFactory
import tools.jackson.databind.json.JsonMapper

class KisBalanceClientTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val credentials = KisCredentials("test-key", "test-secret", "00000000", "01")
    private class Call(val endpoint: KisEndpoint, val headers: Map<String, String>, val query: Map<String, String>)
    private fun reply(json: String, continuation: String = "") = KisReply(mapper.readTree(json), continuation)

    private fun client(balance: (Call) -> KisReply): Pair<KisBalanceClient, MutableList<Call>> {
        val calls = mutableListOf<Call>()
        val transport = object : KisTransport {
            override fun exchange(environment: InvestEnvironment, endpoint: KisEndpoint, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
                val call = Call(endpoint, headers, query).also(calls::add)
                if (endpoint == KisEndpoint.TOKEN) return reply("""{"access_token":"test-token","expires_in":86400}""")
                assertNull(body, "Every broker operation other than token issuance must be a GET")
                return balance(call)
            }
        }
        val log = KisLog()
        return KisBalanceClient(transport, KisTokenProvider(transport, KisBaseUrls(), log), log) { waits += it } to calls
    }
    private val waits = mutableListOf<Long>()
    private fun domestic(extra: String = "") = """{"rt_cd":"0"$extra,"output1":[{"pdno":"005930"}],"output2":[{}]}"""

    @Test
    fun `domestic request uses the paper TR and documented parameters`() {
        val (client, calls) = client { reply(domestic()) }
        assertEquals(1, client.fetch(InvestEnvironment.KR_DEMO, credentials).pages.size)
        assertEquals("VTTC8434R", calls.last().headers["tr_id"])
        assertEquals("01", calls.last().query["INQR_DVSN"])
        assertEquals("Bearer test-token", calls.last().headers["authorization"])
    }

    @Test
    fun `all US paper exchanges are fetched`() {
        val (client, calls) = client { reply("""{"rt_cd":"0","output1":[],"output2":{}}""") }
        client.fetch(InvestEnvironment.US_DEMO, credentials)
        val balanceCalls = calls.filter { it.endpoint != KisEndpoint.TOKEN }
        assertEquals(listOf("NASD", "NYSE", "AMEX"), balanceCalls.map { it.query["OVRS_EXCG_CD"] })
        assertTrue(balanceCalls.all { it.headers["tr_id"] == "VTTS3012R" })
    }

    @Test
    fun `continuation requests use the next cursor and N header, repeated cursors fail`() {
        var page = 0
        val (client, calls) = client {
            page++
            if (page == 1) reply(domestic(""","ctx_area_fk100":"cursor-fk","ctx_area_nk100":"cursor-nk""""), "M") else reply(domestic(), "D")
        }
        assertEquals(2, client.fetch(InvestEnvironment.KR_DEMO, credentials).pages.size)
        assertEquals("N", calls.last().headers["tr_cont"])
        assertEquals("cursor-nk", calls.last().query["CTX_AREA_NK100"])
        val (looping, _) = client { reply(domestic(""","ctx_area_fk100":"same","ctx_area_nk100":"same""""), "M") }
        assertEquals(KisErrorKind.PAGINATION_FAILED, assertThrows<KisFailure> { looping.fetch(InvestEnvironment.KR_DEMO, credentials) }.kind)
    }

    @Test
    fun `token is reused`() {
        val (client, calls) = client { reply(domestic()) }
        repeat(2) { client.fetch(InvestEnvironment.KR_DEMO, credentials) }
        assertEquals(1, calls.count { it.endpoint == KisEndpoint.TOKEN })
    }

    @Test
    fun `broker rejections log only structured codes and never secrets or raw messages`() {
        val logger = LoggerFactory.getLogger("broker.kis") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            for (brokerCode in listOf("APBK0000", "test-secret 00000000")) {
                val (client, _) = client { reply("""{"rt_cd":"1","msg_cd":"$brokerCode","msg1":"test-secret 00000000"}""") }
                val failure = assertThrows<KisFailure> { client.fetch(InvestEnvironment.KR_DEMO, credentials) }
                assertEquals(KisErrorKind.BROKER_REJECTED, failure.kind)
                val event = appender.list.last().keyValuePairs.associate { it.key to it.value }
                assertEquals("balance.response", event["event"])
                assertEquals("BROKER_REJECTED", event["errorClass"])
                assertEquals(if (brokerCode == "APBK0000") brokerCode else null, event["brokerCode"])
            }
            val logs = appender.list.joinToString { it.formattedMessage + it.keyValuePairs }
            for (secret in listOf("test-secret", "test-token", "test-key", "00000000")) assertFalse(logs.contains(secret))
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `KIS-wide congestion EGW00215 on the domestic balance is retried, in either reply shape`() {
        for (busy in listOf<() -> KisReply>(
            { throw KisFailure(KisErrorKind.UPSTREAM_HTTP_ERROR, brokerCode = "EGW00215") },
            { reply("""{"rt_cd":"1","msg_cd":"EGW00215","msg1":"x"}""") },
        )) {
            var n = 0
            val (client, calls) = client { if (++n == 1) busy() else reply(domestic()) }
            assertEquals(1, client.fetch(InvestEnvironment.KR_DEMO, credentials).pages.size)
            assertEquals(2, calls.count { it.endpoint == KisEndpoint.DOMESTIC_BALANCE })
        }
        assertEquals(listOf(500L, 500L), waits)
    }

    @Test
    fun `retries stop after two, other codes and the overseas API are not retried`() {
        val (always, calls) = client { reply("""{"rt_cd":"1","msg_cd":"EGW00215","msg1":"x"}""") }
        val failure = assertThrows<KisFailure> { always.fetch(InvestEnvironment.KR_DEMO, credentials) }
        assertEquals(KisErrorKind.BROKER_REJECTED, failure.kind)
        assertEquals("EGW00215", failure.brokerCode)
        assertEquals(3, calls.count { it.endpoint == KisEndpoint.DOMESTIC_BALANCE })
        val (other, otherCalls) = client { throw KisFailure(KisErrorKind.UPSTREAM_HTTP_ERROR, brokerCode = "EGW00201") }
        assertThrows<KisFailure> { other.fetch(InvestEnvironment.KR_DEMO, credentials) }
        assertEquals(1, otherCalls.count { it.endpoint == KisEndpoint.DOMESTIC_BALANCE })
        val (overseas, overseasCalls) = client { throw KisFailure(KisErrorKind.UPSTREAM_HTTP_ERROR, brokerCode = "EGW00215") }
        assertThrows<KisFailure> { overseas.fetch(InvestEnvironment.US_DEMO, credentials) }
        assertEquals(1, overseasCalls.count { it.endpoint == KisEndpoint.OVERSEAS_BALANCE })
    }
}
