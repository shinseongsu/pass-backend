package com.pass.broker.fake

import com.pass.broker.fake.application.FakeBrokerState
import com.pass.broker.fake.presentation.FakeAdminController
import com.pass.broker.fake.presentation.KisFakeController
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletResponse
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

class KisFakeControllerTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val state = FakeBrokerState(pageSize = 1)
    private val mvc = MockMvcBuilders.standaloneSetup(KisFakeController(state), FakeAdminController(state)).build()
    private val domestic = KisFakeController.DOMESTIC_BALANCE_PATH
    private val overseas = KisFakeController.OVERSEAS_BALANCE_PATH

    private fun json(response: MockHttpServletResponse): JsonNode = mapper.readTree(response.contentAsString)

    private fun token(): String = json(mvc.perform(post("/oauth2/tokenP").contentType(MediaType.APPLICATION_JSON)
        .content("""{"grant_type":"client_credentials","appkey":"test-key","appsecret":"test-secret"}""")).andReturn().response)
        .get("access_token").asString()

    private fun balance(path: String, token: String, trId: String, cont: String = "", cursor: String = "", exchange: String = "NASD") =
        mvc.perform(get(path).header("authorization", "Bearer $token").header("appkey", "test-key").header("appsecret", "test-secret")
            .header("tr_id", trId).header("tr_cont", cont).header("custtype", "P")
            .param("CANO", "00000000").param("ACNT_PRDT_CD", "01").param("OVRS_EXCG_CD", exchange).param("TR_CRCY_CD", "USD")
            .param("CTX_AREA_NK100", cursor).param("CTX_AREA_NK200", cursor)).andReturn().response

    private fun arm(body: String) = mvc.perform(post("/internal/v1/admin/fake/scenarios").contentType(MediaType.APPLICATION_JSON).content(body))
        .andReturn().response

    @Test
    fun `domestic balance pages with tr_cont and cursors like KIS`() {
        val token = token()
        val first = balance(domestic, token, "VTTC8434R")
        assertEquals("M", first.getHeader("tr_cont"))
        val firstBody = json(first)
        assertEquals("0", firstBody.get("rt_cd").asString())
        assertEquals("900001", firstBody.get("output1").get(0).get("pdno").asString())
        assertEquals("1000000", firstBody.get("output2").get(0).get("dnca_tot_amt").asString())
        val second = balance(domestic, token, "VTTC8434R", "N", firstBody.get("ctx_area_nk100").asString())
        assertEquals("D", second.getHeader("tr_cont"))
        assertEquals("900002", json(second).get("output1").get(0).get("pdno").asString())
    }

    @Test
    fun `overseas balance is filtered by exchange`() {
        val token = token()
        assertEquals("FKNY", json(balance(overseas, token, "VTTS3012R", exchange = "NYSE")).get("output1").get(0).get("ovrs_pdno").asString())
        assertEquals(0, json(balance(overseas, token, "VTTS3012R", exchange = "AMEX")).get("output1").size())
    }

    @Test
    fun `live TR ids and unknown tokens are refused`() {
        val token = token()
        assertEquals("FAKE0402", json(balance(domestic, token, "TTTC8434R")).get("msg_cd").asString())
        assertEquals("FAKE0402", json(balance(overseas, token, "TTTS3012R")).get("msg_cd").asString())
        assertEquals(500, balance(domestic, "not-issued", "VTTC8434R").status)
    }

    @Test
    fun `scenarios fire the requested number of times`() {
        val token = token()
        assertEquals(204, arm("""{"name":"REJECT","match":{"path":"$domestic"},"msgCd":"APBK0000"}""").status)
        assertEquals("APBK0000", json(balance(domestic, token, "VTTC8434R")).get("msg_cd").asString())
        assertEquals("0", json(balance(domestic, token, "VTTC8434R")).get("rt_cd").asString())
        arm("""{"name":"HTTP_500_NO_BODY","match":{"path":"$domestic"}}""")
        val failed = balance(domestic, token, "VTTC8434R")
        assertEquals(500, failed.status)
        assertTrue(failed.contentAsString.isEmpty())
        arm("""{"name":"PAGINATION_LOOP","match":{"path":"$domestic"},"times":2}""")
        val loop = json(balance(domestic, token, "VTTC8434R"))
        assertEquals(loop.get("ctx_area_nk100").asString(), json(balance(domestic, token, "VTTC8434R", "N", loop.get("ctx_area_nk100").asString())).get("ctx_area_nk100").asString())
        assertEquals(400, arm("""{"name":"REJECT","match":{"path":"$domestic"},"msgCd":"bad"}""").status)
    }

    @Test
    fun `request counts show exactly what the fake broker received`() {
        val token = token()
        balance(domestic, token, "VTTC8434R")
        val counts = json(mvc.perform(get("/internal/v1/admin/fake/requests")).andReturn().response)
        assertEquals(1, counts.get("/oauth2/tokenP").asInt())
        assertEquals(1, counts.get(domestic).asInt())
        mvc.perform(post("/internal/v1/admin/fake/reset"))
        assertEquals(0, json(mvc.perform(get("/internal/v1/admin/fake/requests")).andReturn().response).size())
    }
}
