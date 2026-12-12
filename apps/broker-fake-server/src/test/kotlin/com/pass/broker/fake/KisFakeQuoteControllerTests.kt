package com.pass.broker.fake

import com.pass.broker.fake.application.FakeBrokerState
import com.pass.broker.fake.presentation.KisFakeController
import com.pass.broker.fake.presentation.KisFakeQuoteController
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import tools.jackson.databind.json.JsonMapper

class KisFakeQuoteControllerTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val state = FakeBrokerState(pageSize = 1)
    private val mvc = MockMvcBuilders.standaloneSetup(KisFakeController(state), KisFakeQuoteController(state)).build()

    private fun token(): String = mapper.readTree(mvc.perform(post("/oauth2/tokenP").contentType(MediaType.APPLICATION_JSON)
        .content("""{"grant_type":"client_credentials","appkey":"k","appsecret":"s"}""")).andReturn().response.contentAsString)
        .get("access_token").asString()

    private fun call(path: String, trId: String, vararg params: Pair<String, String>) = mapper.readTree(
        mvc.perform(get(path).header("authorization", "Bearer ${token()}").header("appkey", "k").header("appsecret", "s")
            .header("tr_id", trId).apply { params.forEach { param(it.first, it.second) } }).andReturn().response.contentAsString)

    @Test
    fun `domestic and overseas prices answer with the documented fields`() {
        val kr = call(KisFakeQuoteController.DOMESTIC_PATH, "FHKST01010100", "FID_COND_MRKT_DIV_CODE" to "J", "FID_INPUT_ISCD" to "005930")
        assertEquals("0", kr.get("rt_cd").asString())
        val price = BigDecimal(kr.get("output").get("stck_prpr").asString())
        val base = BigDecimal(kr.get("output").get("stck_sdpr").asString())
        assertTrue(price.subtract(base).abs() <= base.multiply(BigDecimal("0.031")))
        val us = call(KisFakeQuoteController.OVERSEAS_PATH, "HHDFS00000300", "AUTH" to "", "EXCD" to "NAS", "SYMB" to "AAPL")
        assertEquals(4, BigDecimal(us.get("output").get("last").asString()).scale())
    }

    @Test
    fun `wrong TR, market code or exchange is rejected like KIS`() {
        assertEquals("FAKE0402", call(KisFakeQuoteController.DOMESTIC_PATH, "VTTC8434R", "FID_COND_MRKT_DIV_CODE" to "J",
            "FID_INPUT_ISCD" to "005930").get("msg_cd").asString())
        assertEquals("FAKE0400", call(KisFakeQuoteController.DOMESTIC_PATH, "FHKST01010100", "FID_COND_MRKT_DIV_CODE" to "UN",
            "FID_INPUT_ISCD" to "005930").get("msg_cd").asString())
        assertEquals("FAKE0400", call(KisFakeQuoteController.OVERSEAS_PATH, "HHDFS00000300", "EXCD" to "TSE", "SYMB" to "7203")
            .get("msg_cd").asString())
    }
}
