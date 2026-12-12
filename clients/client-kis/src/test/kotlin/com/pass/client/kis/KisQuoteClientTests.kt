package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

class KisQuoteClientTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val credentials = KisCredentials("test-key", "test-secret", "00000000", "01")
    private val calls = mutableListOf<Triple<KisEndpoint, Map<String, String>, Map<String, String>>>()

    private fun client(answer: String): KisQuoteClient {
        val transport = object : KisTransport {
            override fun exchange(environment: InvestEnvironment, endpoint: KisEndpoint, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
                if (endpoint == KisEndpoint.TOKEN) return KisReply(mapper.readTree("""{"access_token":"t","expires_in":86400}"""), "")
                assertNull(body)
                calls += Triple(endpoint, headers, query)
                return KisReply(mapper.readTree(answer), "")
            }
        }
        val log = KisLog()
        return KisQuoteClient(transport, KisTokenProvider(transport, KisBaseUrls(), log), log)
    }

    @Test
    fun `domestic price uses FHKST01010100 with the KRX market code`() {
        val quote = client("""{"rt_cd":"0","output":{"stck_prpr":"71200","stck_sdpr":"71500","stck_oprc":"71400","stck_hgpr":"71800","stck_lwpr":"71000","acml_vol":"123"}}""")
            .fetch(InvestEnvironment.KR_DEMO, credentials, null, "005930")
        assertEquals(KisQuote(BigDecimal("71200"), BigDecimal("71500"), BigDecimal("71400"), BigDecimal("71800"), BigDecimal("71000"), BigDecimal("123")), quote)
        val (endpoint, headers, query) = calls.single()
        assertEquals(KisEndpoint.DOMESTIC_PRICE, endpoint)
        assertEquals("FHKST01010100", headers["tr_id"])
        assertEquals(mapOf("FID_COND_MRKT_DIV_CODE" to "J", "FID_INPUT_ISCD" to "005930"), query)
    }

    @Test
    fun `overseas price uses HHDFS00000300 with EXCD and SYMB`() {
        val quote = client("""{"rt_cd":"0","output":{"last":"189.4500","base":"190.0000","tvol":"10"}}""")
            .fetch(InvestEnvironment.US_DEMO, credentials, "NAS", "AAPL")
        assertEquals(BigDecimal("189.4500"), quote.price)
        assertEquals(BigDecimal("190.0000"), quote.base)
        assertEquals("HHDFS00000300", calls.single().second["tr_id"])
        assertEquals(mapOf("AUTH" to "", "EXCD" to "NAS", "SYMB" to "AAPL"), calls.single().third)
    }

    @Test
    fun `rejections and empty prices fail`() {
        val rejected = assertThrows<KisFailure> {
            client("""{"rt_cd":"1","msg_cd":"APBK0001"}""").fetch(InvestEnvironment.KR_DEMO, credentials, null, "005930")
        }
        assertEquals(KisErrorKind.BROKER_REJECTED, rejected.kind)
        assertEquals("APBK0001", rejected.brokerCode)
        val empty = assertThrows<KisFailure> {
            client("""{"rt_cd":"0","output":{"last":"","base":""}}""").fetch(InvestEnvironment.US_DEMO, credentials, "NAS", "ZZZZ")
        }
        assertEquals(KisErrorKind.INVALID_SYMBOL, empty.kind)
        assertThrows<KisFailure> { client("{}").fetch(InvestEnvironment.KR_LIVE, credentials, null, "005930") }
    }
}
