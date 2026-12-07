package com.pass.account

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.assertThrows
import org.springframework.mock.env.MockEnvironment
import tools.jackson.databind.json.JsonMapper
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import org.slf4j.LoggerFactory

class KisAccountServiceTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val credentials = Credentials("test-key", "test-secret", "00000000", "01")
    private val audit = AccountLog(mapper)
    private fun reply(json: String, continuation: String = "") = KisReply(mapper.readTree(json), continuation)
    private class Call(val domain: String, val path: String, val headers: Map<String, String>, val query: Map<String, String>)
    private fun service(balance: (Call) -> KisReply): Pair<KisAccountService, MutableList<Call>> {
        val calls = mutableListOf<Call>()
        val transport = object : KisTransport {
            override fun exchange(domain: String, path: String, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
                val call = Call(domain, path, headers, query); calls += call
                if (path == "/oauth2/tokenP") {
                    assertEquals("client_credentials", body?.get("grant_type"))
                    return reply("""{"access_token":"test-token","expires_in":86400}""")
                }
                assertNull(body, "Every broker operation other than token issuance must be a GET")
                return balance(call)
            }
        }
        return KisAccountService(transport, audit) to calls
    }
    private fun domestic() = """{"rt_cd":"0","output1":[{"pdno":"005930","prdt_name":"테스트 주식","hldg_qty":"2","ord_psbl_qty":"1","pchs_avg_pric":"100","pchs_amt":"200","prpr":"110","evlu_amt":"220","evlu_pfls_amt":"20","evlu_pfls_rt":"10","fltt_rt":"-1"},{"pdno":"000000","hldg_qty":"0"}],"output2":[{"evlu_amt_smtl_amt":"220","pchs_amt_smtl_amt":"200","evlu_pfls_smtl_amt":"20","dnca_tot_amt":"500","tot_evlu_amt":"720"}]}"""

    @Test fun `domestic protocol and response do not expose secrets`() {
        val (service, calls) = service { reply(domestic()) }
        val result = service.query(InvestEnvironment.KR_DEMO, credentials, "test-domestic")
        assertEquals(1, result.holdings.size)
        assertEquals("10.0000", result.summary.profitRate)
        assertEquals("500", result.summary.cash)
        assertEquals("VTTC8434R", calls.last().headers["tr_id"])
        assertEquals("https://openapivts.koreainvestment.com:29443", calls.last().domain)
        assertEquals("01", calls.last().query["INQR_DVSN"])
        val browserJson = mapper.writeValueAsString(result)
        for (sensitive in listOf("test-token", "test-key", "test-secret", "00000000", "CANO", "authorization")) assertFalse(browserJson.contains(sensitive))
    }

    @Test fun `all US paper exchanges are fetched and summed with decimal precision`() {
        val (service, calls) = service { call ->
            reply("""{"rt_cd":"0","output1":[{"ovrs_pdno":"${call.query["OVRS_EXCG_CD"]}","ovrs_item_name":"테스트","ovrs_cblc_qty":"1","ord_psbl_qty":"1","pchs_avg_pric":"0.1","frcr_pchs_amt1":"0.1","now_pric2":"0.2","ovrs_stck_evlu_amt":"0.2","frcr_evlu_pfls_amt":"0.1","evlu_pfls_rt":"100","ovrs_excg_cd":"${call.query["OVRS_EXCG_CD"]}"}],"output2":{}}""")
        }
        val result = service.query(InvestEnvironment.US_DEMO, credentials, "test-us")
        assertEquals(listOf("NASD", "NYSE", "AMEX"), calls.filter { it.path != "/oauth2/tokenP" }.map { it.query["OVRS_EXCG_CD"] })
        assertTrue(calls.filter { it.path != "/oauth2/tokenP" }.all { it.headers["tr_id"] == "VTTS3012R" })
        assertEquals("0.6", result.summary.valuation)
        assertEquals("0.3", result.summary.profit)
        assertNull(result.summary.cash)
        assertNull(result.summary.totalAssets)
    }

    @Test fun `continuation requests use next cursor and N header`() {
        var page = 0
        val (service, calls) = service {
            page++
            if (page == 1) reply(domestic().dropLast(1) + """, "ctx_area_fk100":"cursor-fk","ctx_area_nk100":"cursor-nk"}""", "M") else reply(domestic(), "D")
        }
        val result = service.query(InvestEnvironment.KR_DEMO, credentials, "test-pages")
        assertEquals(2, result.holdings.size)
        assertEquals("N", calls.last().headers["tr_cont"])
        assertEquals("cursor-nk", calls.last().query["CTX_AREA_NK100"])
    }

    @Test fun `repeated cursors fail rather than returning incomplete data`() {
        val (service, _) = service { reply(domestic().dropLast(1) + """, "ctx_area_fk100":"same","ctx_area_nk100":"same"}""", "M") }
        assertEquals("PAGINATION_FAILED", assertThrows<AccountFailure> { service.query(InvestEnvironment.KR_DEMO, credentials, "test-repeated") }.code)
    }

    @Test fun `upstream messages are never returned to browser`() {
        val (service, _) = service { reply("""{"rt_cd":"1","msg1":"test-secret 00000000"}""") }
        val error = assertThrows<AccountFailure> { service.query(InvestEnvironment.KR_DEMO, credentials, "test-rejection") }
        assertEquals("BROKER_REJECTED", error.code)
        assertFalse(error.message.contains("test-secret"))
    }

    @Test fun `broker rejections log only structured codes and never raw messages`() {
        val logger = LoggerFactory.getLogger("account.audit") as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            for (brokerCode in listOf("APBK0000", "12345678", "test-secret 00000000")) {
                val (service, _) = service {
                    reply("""{"rt_cd":"1","msg_cd":"$brokerCode","msg1":"test-secret 00000000"}""")
                }
                assertThrows<AccountFailure> { service.query(InvestEnvironment.KR_DEMO, credentials, "test-code") }
                val event = mapper.readTree(appender.list.last().formattedMessage)
                assertEquals("balance.response", event.get("stage").asString())
                assertEquals("BROKER_REJECTED", event.get("code").asString())
                if (brokerCode in listOf("APBK0000", "12345678")) assertEquals(brokerCode, event.get("brokerCode").asString())
                else assertTrue(event.get("brokerCode").isNull)
            }
            val logs = appender.list.joinToString { it.formattedMessage }
            for (secret in listOf("test-secret", "test-token", "test-key", "00000000")) assertFalse(logs.contains(secret))
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    @Test fun `invalid or absent environment never falls back to live`() {
        assertThrows<AccountFailure> { InvestEnvironment.parse(null) }
        assertThrows<AccountFailure> { InvestEnvironment.parse("live") }
        val resolver = CredentialResolver(MockEnvironment())
        val error = assertThrows<AccountFailure> { resolver.resolve(InvestEnvironment.US_LIVE) }
        assertEquals("CONFIGURATION_REQUIRED", error.code)
    }

    @Test fun `token is reused within the selected environment`() {
        val (service, calls) = service { reply(domestic()) }
        repeat(2) { service.query(InvestEnvironment.KR_DEMO, credentials, "test-cache") }
        assertEquals(1, calls.count { it.path == "/oauth2/tokenP" })
    }
}
