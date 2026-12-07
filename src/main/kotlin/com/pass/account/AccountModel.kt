package com.pass.account

enum class InvestEnvironment(val id: String, val live: Boolean, val us: Boolean) {
    KR_LIVE("kr-live", true, false), US_LIVE("us-live", true, true),
    KR_DEMO("kr-demo", false, false), US_DEMO("us-demo", false, true);
    val currency get() = if (us) "USD" else "KRW"
    val domain get() = if (live) "https://openapi.koreainvestment.com:9443" else "https://openapivts.koreainvestment.com:29443"
    val trId get() = if (us) { if (live) "TTTS3012R" else "VTTS3012R" } else { if (live) "TTTC8434R" else "VTTC8434R" }
    val apiId get() = if (us) "v1_해외주식-006" else "v1_국내주식-006"
    val path get() = if (us) "/uapi/overseas-stock/v1/trading/inquire-balance" else "/uapi/domestic-stock/v1/trading/inquire-balance"
    companion object {
        fun parse(value: String?) = entries.find { it.id == value }
            ?: throw AccountFailure("INVALID_ENVIRONMENT", "올바른 투자 환경을 선택해 주세요.", 400)
    }
}

data class Holding(
    val id: String, val symbol: String, val name: String, val exchange: String, val currency: String,
    val quantity: String, val availableQuantity: String, val averagePrice: String?, val currentPrice: String?,
    val purchaseAmount: String?, val valuation: String?, val profit: String?, val profitRate: String?, val priceChangeRate: String?
)
data class AccountSummary(val valuation: String?, val purchaseAmount: String?, val profit: String?, val profitRate: String?, val cash: String?, val totalAssets: String?)
data class AccountSnapshot(val environment: String, val currency: String, val updatedAt: String, val summary: AccountSummary, val holdings: List<Holding>, val notices: List<String>)
class AccountFailure(val code: String, override val message: String, val status: Int = 502) : RuntimeException(message)

// Never use a data class here: its generated toString would include secrets.
class Credentials(val appKey: String, val appSecret: String, val account: String, val product: String)
