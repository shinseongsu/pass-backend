package com.pass.contracts.internal.risk

import com.fasterxml.jackson.annotation.JsonFormat
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.time.Instant

/**
 * `POST /internal/v1/risk/checks` (05 6-7), trade-server only. The user is the signed `X-Pass-User-Id`; [userId] must
 * equal it (risk refuses a mismatch). The same [orderId] again returns the stored decision without reserving twice.
 */
data class RiskCheckRequest(
    val orderId: String,
    val clientOrderId: String,
    /** NEW only in the first version (취소는 risk를 거치지 않음, 정정은 1차 범위 밖). */
    val kind: String,
    val userId: String,
    val accountId: String,
    val environment: String,
    val market: Market,
    val exchange: String,
    val symbol: String,
    val side: Side,
    val orderType: OrderType,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val price: BigDecimal?,
    val currency: String,
    /** manual, strategy:<strategy ID> (07 A6). */
    val source: String,
    /** 19-d C-2: KRW to spend of a crypto market buy ([quantity] is 0 then); null otherwise. */
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val orderAmount: BigDecimal? = null,
)

enum class RiskDecision { APPROVED, REJECTED }

/** Always 200 (05 6-7). [rejectCode] is one of [RiskRejectCodes]; [message] is a fixed sentence without prices. */
data class RiskCheckResult(
    val decision: RiskDecision,
    val checkId: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val reservedAmountKrw: BigDecimal?,
    val rejectCode: String?,
    val message: String?,
    val checkedAt: Instant,
    /** True when this answer is the stored one for an [RiskCheckRequest.orderId] seen before. */
    val replayed: Boolean = false,
)

/** Rejection codes of the 05 6-7 table, in check order. */
object RiskRejectCodes {
    const val LIVE_ENV_FORBIDDEN = "LIVE_ENV_FORBIDDEN"
    const val KILL_SWITCH_ON = "KILL_SWITCH_ON"
    const val INSTRUMENT_UNKNOWN = "INSTRUMENT_UNKNOWN"
    const val INSTRUMENT_HALTED = "INSTRUMENT_HALTED"
    const val MARKET_CLOSED = "MARKET_CLOSED"
    const val TICK_SIZE_INVALID = "TICK_SIZE_INVALID"
    const val QUOTE_UNAVAILABLE = "QUOTE_UNAVAILABLE"
    const val QUOTE_STALE = "QUOTE_STALE"
    const val PRICE_TOO_FAR = "PRICE_TOO_FAR"
    const val ORDER_AMOUNT_EXCEEDED = "ORDER_AMOUNT_EXCEEDED"
    const val ORDER_QTY_EXCEEDED = "ORDER_QTY_EXCEEDED"
    const val DAILY_COUNT_EXCEEDED = "DAILY_COUNT_EXCEEDED"
    const val DAILY_AMOUNT_EXCEEDED = "DAILY_AMOUNT_EXCEEDED"
    const val DAILY_LOSS_REACHED = "DAILY_LOSS_REACHED"
    const val CONCENTRATION_EXCEEDED = "CONCENTRATION_EXCEEDED"
    const val SNAPSHOT_STALE = "SNAPSHOT_STALE"
    const val ABNORMAL_REPEAT = "ABNORMAL_REPEAT"
    const val FX_UNAVAILABLE = "FX_UNAVAILABLE"

    /** 19-d: below the market's smallest order (Upbit KRW market 5,000원). */
    const val ORDER_AMOUNT_TOO_SMALL = "ORDER_AMOUNT_TOO_SMALL"

    /** 11단계: the strategy's own limits (05 6-7 STRATEGY 범위). strategy-server turns the strategy off on these. */
    const val STRATEGY_ORDER_AMOUNT_EXCEEDED = "STRATEGY_ORDER_AMOUNT_EXCEEDED"
    const val STRATEGY_DAILY_COUNT_EXCEEDED = "STRATEGY_DAILY_COUNT_EXCEEDED"
    const val STRATEGY_DAILY_AMOUNT_EXCEEDED = "STRATEGY_DAILY_AMOUNT_EXCEEDED"
    val STRATEGY_LIMITS = setOf(STRATEGY_ORDER_AMOUNT_EXCEEDED, STRATEGY_DAILY_COUNT_EXCEEDED, STRATEGY_DAILY_AMOUNT_EXCEEDED)
}
