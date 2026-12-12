package com.pass.account.presentation

import com.fasterxml.jackson.annotation.JsonInclude
import com.pass.account.domain.AccountSnapshot
import com.pass.core.Market
import java.math.BigDecimal

data class AccountResponse(
    val environment: String,
    val currency: String,
    val updatedAt: String,
    val summary: AccountSummaryResponse,
    val holdings: List<HoldingResponse>,
    val notices: List<String>,
) {
    companion object {
        fun from(snapshot: AccountSnapshot): AccountResponse {
            val env = snapshot.environment
            val summary = snapshot.summary
            return AccountResponse(
                environment = env.id,
                currency = env.currency,
                updatedAt = snapshot.updatedAt.toString(),
                summary = AccountSummaryResponse(
                    summary.valuation.decimal(), summary.purchaseAmount.decimal(), summary.profit.decimal(),
                    summary.profitRate.decimal(), summary.cash.decimal(), summary.totalAssets.decimal(),
                ),
                holdings = snapshot.holdings.mapIndexed { index, holding ->
                    HoldingResponse(
                        "${env.id}-$index", holding.symbol, holding.name, holding.exchange, holding.currency,
                        holding.quantity.toPlainString(), holding.availableQuantity.toPlainString(),
                        holding.averagePrice.decimal(), holding.currentPrice.decimal(), holding.purchaseAmount.decimal(),
                        holding.valuation.decimal(), holding.profit.decimal(), holding.profitRate.decimal(),
                        holding.priceChangeRate.decimal(), holding.priceStatus,
                    )
                },
                notices = if (env.market == Market.CRYPTO) listOf(
                    "코인 가상계좌입니다. 실제 돈과 코인은 오가지 않습니다.",
                    "체결가는 업비트 원화 마켓 시세입니다. 수수료는 사고팔 때 0.05%로 계산한 추정값입니다.",
                    "가상자산 소득 과세는 2029-01-01 시행 예정이라 세금을 계산하지 않습니다.",
                ) else if (env.virtual) listOf(
                    "가상계좌입니다. 실제 돈과 주문은 오가지 않습니다.",
                    "수수료·세금은 계좌 규칙의 요율로 계산한 추정값입니다.",
                    "평가금액은 마지막으로 받은 체결가 기준이며, 체결가를 받기 전이나 내 계좌 계산에 쓸 수 없는 시세 출처(토스·KRX)뿐이면 비어 있습니다.",
                ) else if (env.us) listOf(
                    "미국 계좌의 금액은 USD 기준입니다. 원화 환산 수익률과 다를 수 있습니다.",
                    "미국 주간거래 종목의 현재가·평가손익은 주간시세와 다를 수 있습니다.",
                    "이 잔고 API는 달러 예수금을 제공하지 않아 예수금과 계좌 총자산을 표시하지 않습니다.",
                ) else listOf("현재가와 등락률은 KRX 기준입니다. 평가손익은 실현손익과 다를 수 있습니다."),
            )
        }
    }
}

data class AccountSummaryResponse(
    val valuation: String?, val purchaseAmount: String?, val profit: String?,
    val profitRate: String?, val cash: String?, val totalAssets: String?,
)

data class HoldingResponse(
    val id: String, val symbol: String, val name: String, val exchange: String, val currency: String,
    val quantity: String, val availableQuantity: String, val averagePrice: String?, val currentPrice: String?,
    val purchaseAmount: String?, val valuation: String?, val profit: String?, val profitRate: String?, val priceChangeRate: String?,
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val priceStatus: String? = null,
)

private fun BigDecimal?.decimal(): String? = this?.toPlainString()
