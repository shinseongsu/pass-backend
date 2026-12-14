package com.pass.contracts.internal.trade

/**
 * `POST /internal/v1/orders` (05 6-6, 07 A6): a strategy's order, strategy-server only. The user is the signed
 * `X-Pass-User-Id` (the strategy's owner); the fields are the screen's new order (05 6-1) plus [source]
 * (`strategy:<strategy ID>`). Amounts are strings so nothing is rounded on the way.
 */
data class StrategyOrderRequest(
    val clientOrderId: String,
    val accountId: String,
    val environment: String,
    val symbol: String,
    val exchangeCode: String?,
    val side: String,
    val orderType: String,
    val quantity: String?,
    val price: String?,
    val currency: String,
    /** KRW to spend of a crypto market buy (19-d C-2); null otherwise. */
    val amount: String?,
    val source: String,
)

/** The part of trade's order answer (05 6-1 응답) a strategy keeps. trade sends more fields; receivers ignore them. */
data class StrategyOrderResult(
    val orderId: String,
    val clientOrderId: String,
    val status: String,
    val rejectKind: String?,
    val rejectCode: String?,
    val replayed: Boolean,
)

/** The only `source` shape trade accepts on the internal path. */
object StrategySources {
    const val PREFIX = "strategy:"
    val PATTERN = Regex("strategy:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")

    fun of(strategyId: String) = "$PREFIX$strategyId"
}
