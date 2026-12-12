package com.pass.broker.kis.infrastructure.kis

import com.pass.broker.kis.application.BrokerFailure
import com.pass.client.kis.KisBalancePages
import com.pass.client.kis.number
import com.pass.client.kis.text
import com.pass.contracts.internal.broker.BalanceHolding
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BalanceSummary
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.Broker
import com.pass.core.Currency
import java.math.BigDecimal
import java.time.Instant
import tools.jackson.databind.JsonNode

/** KIS balance pages → broker contract. The only place KIS balance field names are read. */
internal object KisBalanceMapper {
    fun snapshot(pages: KisBalancePages, asOf: Instant = Instant.now()): BalanceSnapshot {
        val env = pages.environment
        val holdings = pages.pages.flatMap { holdings(env.us, it) }
        val summary = if (env.us) summaryFromHoldings(holdings)
            else domesticSummary(pages.pages.firstOrNull() ?: throw invalid("계좌 요약 정보를 확인할 수 없습니다."))
        return BalanceSnapshot(env.id, Broker.KIS, asOf, if (env.us) Currency.USD else Currency.KRW, summary, holdings)
    }

    // kis-docs: 주식잔고조회 B50:G101; 해외주식 잔고 B45:G63.
    private fun holdings(us: Boolean, json: JsonNode): List<BalanceHolding> {
        val rows = json.get("output1")?.takeIf { it.isArray } ?: throw invalid("계좌 조회 응답의 종목 목록을 확인할 수 없습니다.")
        return rows.mapNotNull { row ->
            val symbol = row.text(if (us) "ovrs_pdno" else "pdno")
            if (symbol.isBlank()) return@mapNotNull null
            val quantity = row.number(if (us) "ovrs_cblc_qty" else "hldg_qty") ?: throw invalid("보유수량을 확인할 수 없습니다.")
            if (quantity <= BigDecimal.ZERO) return@mapNotNull null
            BalanceHolding(
                symbol = symbol,
                name = row.text(if (us) "ovrs_item_name" else "prdt_name"),
                exchange = if (us) row.text("ovrs_excg_cd") else "KRX",
                quantity = quantity,
                availableQuantity = row.number("ord_psbl_qty") ?: throw invalid("주문가능수량을 확인할 수 없습니다."),
                averagePrice = row.number("pchs_avg_pric"),
                currentPrice = row.number(if (us) "now_pric2" else "prpr"),
                purchaseAmount = row.number(if (us) "frcr_pchs_amt1" else "pchs_amt"),
                valuation = row.number(if (us) "ovrs_stck_evlu_amt" else "evlu_amt"),
                profit = row.number(if (us) "frcr_evlu_pfls_amt" else "evlu_pfls_amt"),
                profitRate = row.number("evlu_pfls_rt"),
                priceChangeRate = if (us) null else row.number("fltt_rt"),
            )
        }
    }

    private fun domesticSummary(json: JsonNode): BalanceSummary {
        val output = json.get("output2")
        val summary = if (output?.isArray == true) output.firstOrNull() else output?.takeIf { it.isObject }
        if (summary == null) throw invalid("계좌 요약 정보를 확인할 수 없습니다.")
        return BalanceSummary(
            valuation = summary.number("evlu_amt_smtl_amt"),
            purchaseAmount = summary.number("pchs_amt_smtl_amt"),
            profit = summary.number("evlu_pfls_smtl_amt"),
            cash = summary.number("dnca_tot_amt"),
            totalAssets = summary.number("tot_evlu_amt"),
        )
    }

    // The overseas balance API has no USD cash, so cash and total assets stay empty (docs/계좌조회_구현.md).
    private fun summaryFromHoldings(holdings: List<BalanceHolding>) = BalanceSummary(
        valuation = sum(holdings.map { it.valuation }),
        purchaseAmount = sum(holdings.map { it.purchaseAmount }),
        profit = sum(holdings.map { it.profit }),
        cash = null,
        totalAssets = null,
    )

    private fun sum(values: List<BigDecimal?>): BigDecimal? =
        if (values.any { it == null }) null else values.fold(BigDecimal.ZERO) { total, value -> total + value!! }

    private fun invalid(detail: String) = BrokerFailure(BrokerErrorCode.INVALID_RESPONSE, detail)
}
