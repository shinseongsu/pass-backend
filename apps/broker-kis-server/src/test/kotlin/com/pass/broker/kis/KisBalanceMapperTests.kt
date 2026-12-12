package com.pass.broker.kis

import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.infrastructure.kis.KisBalanceMapper
import com.pass.client.kis.KisBalancePages
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

class KisBalanceMapperTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private fun pages(env: InvestEnvironment, vararg json: String) = KisBalancePages(env, json.map { mapper.readTree(it) })
    private val domestic = """{"rt_cd":"0","output1":[{"pdno":"005930","prdt_name":"테스트 주식","hldg_qty":"2","ord_psbl_qty":"1","pchs_avg_pric":"100","pchs_amt":"200","prpr":"110","evlu_amt":"220","evlu_pfls_amt":"20","evlu_pfls_rt":"10","fltt_rt":"-1"},{"pdno":"000000","hldg_qty":"0"}],"output2":[{"evlu_amt_smtl_amt":"220","pchs_amt_smtl_amt":"200","evlu_pfls_smtl_amt":"20","dnca_tot_amt":"500","tot_evlu_amt":"720"}]}"""
    private fun us(exchange: String) = """{"rt_cd":"0","output1":[{"ovrs_pdno":"$exchange","ovrs_item_name":"테스트","ovrs_cblc_qty":"1","ord_psbl_qty":"1","pchs_avg_pric":"0.1","frcr_pchs_amt1":"0.1","now_pric2":"0.2","ovrs_stck_evlu_amt":"0.2","frcr_evlu_pfls_amt":"0.1","evlu_pfls_rt":"100","ovrs_excg_cd":"$exchange"}],"output2":{}}"""

    @Test
    fun `domestic rows and summary map field by field and zero quantities are dropped`() {
        val snapshot = KisBalanceMapper.snapshot(pages(InvestEnvironment.KR_DEMO, domestic))
        assertEquals("kr-demo", snapshot.environment)
        assertEquals(Currency.KRW, snapshot.currency)
        assertEquals(1, snapshot.holdings.size)
        val row = snapshot.holdings.single()
        assertEquals("KRX", row.exchange)
        assertEquals("-1", row.priceChangeRate?.toPlainString())
        assertEquals("500", snapshot.summary.cash?.toPlainString())
        assertEquals("720", snapshot.summary.totalAssets?.toPlainString())
        val json = mapper.writeValueAsString(snapshot)
        for (sensitive in listOf("CANO", "authorization", "test-token")) assertFalse(json.contains(sensitive))
    }

    @Test
    fun `US summary is summed from all exchanges with decimal precision and no cash`() {
        val snapshot = KisBalanceMapper.snapshot(pages(InvestEnvironment.US_DEMO, us("NASD"), us("NYSE"), us("AMEX")))
        assertEquals(3, snapshot.holdings.size)
        assertEquals("0.6", snapshot.summary.valuation?.toPlainString())
        assertEquals("0.3", snapshot.summary.profit?.toPlainString())
        assertNull(snapshot.summary.cash)
        assertNull(snapshot.summary.totalAssets)
        assertNull(snapshot.holdings.first().priceChangeRate)
    }

    @Test
    fun `missing lists and quantities are invalid responses`() {
        for (json in listOf("""{"rt_cd":"0"}""", """{"rt_cd":"0","output1":[{"pdno":"1"}],"output2":[{}]}""")) {
            assertEquals(BrokerErrorCode.INVALID_RESPONSE, assertThrows<BrokerFailure> { KisBalanceMapper.snapshot(pages(InvestEnvironment.KR_DEMO, json)) }.code)
        }
    }
}
