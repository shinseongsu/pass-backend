package com.pass.broker.fake.presentation

import com.pass.broker.fake.domain.FakeAccount
import com.pass.broker.fake.domain.FakeHolding
import java.math.BigDecimal

// KIS field names from the 2026-12-07 spec workbook: 주식잔고조회(v1_국내주식-006) B45:B101, 해외주식 잔고(v1_해외주식-006) B40:B73.
internal object KisBalanceBodies {
    fun domesticRow(h: FakeHolding) = mapOf(
        "pdno" to h.symbol, "prdt_name" to h.name, "hldg_qty" to h.quantity.plain(), "ord_psbl_qty" to h.availableQuantity.plain(),
        "pchs_avg_pric" to h.averagePrice.plain(), "pchs_amt" to h.purchaseAmount.plain(), "prpr" to h.currentPrice.plain(),
        "evlu_amt" to h.valuation.plain(), "evlu_pfls_amt" to h.profit.plain(), "evlu_pfls_rt" to h.profitRate.plain(),
        "fltt_rt" to (h.priceChangeRate ?: BigDecimal.ZERO).plain(),
    )

    fun domesticSummary(account: FakeAccount): Map<String, String> {
        val valuation = account.holdings.sumOf { it.valuation }
        val cash = account.cash ?: BigDecimal.ZERO
        return mapOf(
            "dnca_tot_amt" to cash.plain(), "nxdy_excc_amt" to cash.plain(), "prvs_rcdl_excc_amt" to cash.plain(),
            "scts_evlu_amt" to valuation.plain(), "tot_evlu_amt" to valuation.add(cash).plain(),
            "pchs_amt_smtl_amt" to account.holdings.sumOf { it.purchaseAmount }.plain(),
            "evlu_amt_smtl_amt" to valuation.plain(), "evlu_pfls_smtl_amt" to account.holdings.sumOf { it.profit }.plain(),
        )
    }

    fun overseasRow(h: FakeHolding, cano: String, product: String) = mapOf(
        "cano" to cano, "acnt_prdt_cd" to product, "ovrs_pdno" to h.symbol, "ovrs_item_name" to h.name,
        "frcr_evlu_pfls_amt" to h.profit.plain(), "evlu_pfls_rt" to h.profitRate.plain(), "pchs_avg_pric" to h.averagePrice.plain(),
        "ovrs_cblc_qty" to h.quantity.plain(), "ord_psbl_qty" to h.availableQuantity.plain(), "frcr_pchs_amt1" to h.purchaseAmount.plain(),
        "ovrs_stck_evlu_amt" to h.valuation.plain(), "now_pric2" to h.currentPrice.plain(), "tr_crcy_cd" to "USD", "ovrs_excg_cd" to h.exchange,
    )

    fun overseasSummary(rows: List<FakeHolding>) = mapOf(
        "frcr_pchs_amt1" to rows.sumOf { it.purchaseAmount }.plain(),
        "tot_evlu_pfls_amt" to rows.sumOf { it.profit }.plain(),
    )

    fun rejected(msgCd: String, message: String) = mapOf("rt_cd" to "1", "msg_cd" to msgCd, "msg1" to message)

    private fun BigDecimal.plain(): String = stripTrailingZeros().toPlainString()
}
