package com.pass.client.kis

import com.pass.core.InvestEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.jupiter.api.assertThrows
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import tools.jackson.databind.json.JsonMapper

class RestClientKisTransportTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val noWait = KisRequestScheduler(intervalNanos = 0)
    private fun transport(base: String? = null) = RestClientKisTransport(mapper, KisBaseUrls(base), noWait, builder.build())
    private val balancePath = KisEndpoint.DOMESTIC_BALANCE.path

    @Test
    fun `paper GET goes to the official paper domain with encoded query and tr_cont is returned`() {
        server.expect(requestTo("${KisBaseUrls.PAPER}$balancePath?CANO=00000000&OFL_YN="))
            .andExpect(method(HttpMethod.GET)).andExpect(header("tr_id", "VTTC8434R"))
            .andRespond(withSuccess("""{"rt_cd":"0"}""", MediaType.APPLICATION_JSON).headers(HttpHeaders().apply { add("tr_cont", "M") }))
        val reply = transport().exchange(InvestEnvironment.KR_DEMO, KisEndpoint.DOMESTIC_BALANCE, mapOf("tr_id" to "VTTC8434R"),
            linkedMapOf("CANO" to "00000000", "OFL_YN" to ""))
        assertEquals("M", reply.continuation)
        server.verify()
    }

    @Test
    fun `live environments never leave the process`() {
        val failure = assertThrows<KisFailure> {
            transport().exchange(InvestEnvironment.KR_LIVE, KisEndpoint.DOMESTIC_BALANCE, emptyMap(), emptyMap())
        }
        assertEquals(KisErrorKind.CONFIGURATION_REQUIRED, failure.kind)
        server.verify()
    }

    @Test
    fun `the fake broker address replaces only the paper domain`() {
        server.expect(requestTo("http://127.0.0.1:8099/oauth2/tokenP")).andExpect(method(HttpMethod.POST))
            .andRespond(withSuccess("""{"access_token":"t","expires_in":1}""", MediaType.APPLICATION_JSON))
        transport("http://127.0.0.1:8099/").exchange(InvestEnvironment.US_DEMO, KisEndpoint.TOKEN, emptyMap(), emptyMap(), mapOf("grant_type" to "client_credentials"))
        server.verify()
    }

    @Test
    fun `429 and other HTTP failures keep only the broker code`() {
        server.expect(requestTo("${KisBaseUrls.PAPER}$balancePath")).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS))
        assertEquals(KisErrorKind.RATE_LIMITED, assertThrows<KisFailure> {
            transport().exchange(InvestEnvironment.KR_DEMO, KisEndpoint.DOMESTIC_BALANCE, emptyMap(), emptyMap())
        }.kind)
        val failure = transport().httpFailure("""{"msg_cd":"EGW00201","msg1":"test-secret 00000000"}""")
        assertEquals(KisErrorKind.UPSTREAM_HTTP_ERROR, failure.kind)
        assertEquals("EGW00201", failure.brokerCode)
        assertFalse(failure.detail.contains("test-secret"))
        for (body in listOf("<html>test-secret</html>", """{"msg_cd":"test-secret 00000000"}""", "null")) {
            assertNull(transport().httpFailure(body).brokerCode)
        }
    }
}
