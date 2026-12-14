package com.pass.client.kis

import com.pass.core.InvestEnvironment
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

class KisBarClientTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val credentials = KisCredentials("test-key", "test-secret", "00000000", "01")
    private val calls = mutableListOf<Pair<Map<String, String>, Map<String, String>>>()

    private fun client(vararg answers: String): KisBarClient {
        val queue = ArrayDeque(answers.toList())
        val transport = object : KisTransport {
            override fun exchange(environment: InvestEnvironment, endpoint: KisEndpoint, headers: Map<String, String>, query: Map<String, String>, body: Map<String, String>?): KisReply {
                if (endpoint == KisEndpoint.TOKEN) return KisReply(mapper.readTree("""{"access_token":"t","expires_in":86400}"""), "")
                calls += headers to query
                return KisReply(mapper.readTree(queue.removeFirst()), "")
            }
        }
        val log = KisLog()
        return KisBarClient(transport, KisTokenProvider(transport, KisBaseUrls(), log), log)
    }

    private fun domesticRow(date: LocalDate, close: Int) =
        """{"stck_bsop_date":"${date.toString().replace("-", "")}","stck_oprc":"${close - 100}","stck_hgpr":"${close + 200}","stck_lwpr":"${close - 300}","stck_clpr":"$close"}"""

    @Test
    fun `domestic daily bars use FHKST03010100 with adjusted prices, oldest first`() {
        val bars = client("""{"rt_cd":"0","output1":{},"output2":[${domesticRow(LocalDate.of(2026, 12, 11), 71800)},${domesticRow(LocalDate.of(2026, 12, 10), 71000)},{"stck_bsop_date":"","stck_clpr":""}]}""")
            .daily(InvestEnvironment.KR_DEMO, credentials, null, "005930", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 11))
        assertEquals(listOf(LocalDate.of(2026, 12, 10), LocalDate.of(2026, 12, 11)), bars.map { it.date })
        assertEquals(KisDailyBar(LocalDate.of(2026, 12, 10), BigDecimal("70900"), BigDecimal("71200"), BigDecimal("70700"), BigDecimal("71000")), bars.first())
        val (headers, query) = calls.single()
        assertEquals("FHKST03010100", headers["tr_id"])
        assertEquals(mapOf("FID_COND_MRKT_DIV_CODE" to "J", "FID_INPUT_ISCD" to "005930", "FID_INPUT_DATE_1" to "20261201",
            "FID_INPUT_DATE_2" to "20261211", "FID_PERIOD_DIV_CODE" to "D", "FID_ORG_ADJ_PRC" to "0"), query)
    }

    @Test
    fun `a full page of 100 asks again before the oldest day`() {
        val start = LocalDate.of(2026, 1, 1)
        val page1 = (0 until 100).map { domesticRow(start.plusDays(200L - it), 1000 + it) }.joinToString(",")
        val page2 = (0 until 3).map { domesticRow(start.plusDays(100L - it), 500 + it) }.joinToString(",")
        val bars = client("""{"rt_cd":"0","output2":[$page1]}""", """{"rt_cd":"0","output2":[$page2]}""")
            .daily(InvestEnvironment.KR_DEMO, credentials, null, "005930", start.plusDays(99), start.plusDays(200))
        assertEquals(2, calls.size)
        assertEquals(start.plusDays(100).toString().replace("-", ""), calls[1].second["FID_INPUT_DATE_2"])
        assertEquals(102, bars.size)
        assertEquals(start.plusDays(99), bars.first().date)
    }

    @Test
    fun `overseas daily bars use HHDFS76240000 with BYMD and MODP`() {
        val bars = client("""{"rt_cd":"0","output1":{"zdiv":"4"},"output2":[{"xymd":"20261211","open":"190.1000","high":"192.0000","low":"189.5000","clos":"191.2500"}]}""")
            .daily(InvestEnvironment.US_DEMO, credentials, "NAS", "AAPL", LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 11))
        assertEquals(BigDecimal("191.2500"), bars.single().close)
        assertEquals("HHDFS76240000", calls.single().first["tr_id"])
        assertEquals(mapOf("AUTH" to "", "EXCD" to "NAS", "SYMB" to "AAPL", "GUBN" to "0", "BYMD" to "20261211", "MODP" to "1"), calls.single().second)
    }

    @Test
    fun `a rejection fails with the broker code`() {
        val failure = assertThrows<KisFailure> {
            client("""{"rt_cd":"1","msg_cd":"APBK0001"}""").daily(InvestEnvironment.KR_DEMO, credentials, null, "005930",
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 11))
        }
        assertEquals(KisErrorKind.BROKER_REJECTED to "APBK0001", failure.kind to failure.brokerCode)
    }
}
