package com.pass.strategy.domain

/**
 * What a strategy does with trade's answer (07 A7, 아키텍처 T-1·T-2, 사용자 결정 2026-12-13).
 * - [LIMIT]: a limit was reached — the strategy's own (`STRATEGY_*`) or the account's — so the strategy is turned off
 *   (`LIMIT_REACHED`). The user turns it on again.
 * - [PASSING]: the same order may go through later (market closed, kill switch, no fresh quote, trade not reached). A
 *   price condition tries again from the next market day with a new clientOrderId.
 * - everything else is refused for good (wrong tick, not enough cash or shares, unknown instrument …): a price condition
 *   ends as REJECTED with the reason.
 * `UNKNOWN` (sent, answer lost) is never retried: it may exist at trade, and the order event tells.
 */
object RejectKinds {
    val LIMIT = setOf(
        "STRATEGY_ORDER_AMOUNT_EXCEEDED", "STRATEGY_DAILY_COUNT_EXCEEDED", "STRATEGY_DAILY_AMOUNT_EXCEEDED",
        "ORDER_AMOUNT_EXCEEDED", "ORDER_QTY_EXCEEDED", "DAILY_COUNT_EXCEEDED", "DAILY_AMOUNT_EXCEEDED", "DAILY_LOSS_REACHED",
        "CONCENTRATION_EXCEEDED",
    )

    val PASSING = setOf(
        "MARKET_CLOSED", "KILL_SWITCH_ON", "INSTRUMENT_HALTED", "QUOTE_UNAVAILABLE", "QUOTE_STALE", "SNAPSHOT_STALE",
        "FX_UNAVAILABLE", "ABNORMAL_REPEAT", "RISK_UNAVAILABLE", "KILL_SWITCH", "RATE_LIMITED", "TRADE_NOT_READY",
    )

    /** Most attempts a price condition gets before it ends as REJECTED. */
    const val MAX_ATTEMPTS = 5

    enum class Outcome { TAKEN, LIMIT, PASSING, FINAL }

    /** [result]: trade's order status or REFUSED / NOT_SENT / UNKNOWN; [code]: the refusal code. */
    fun of(result: String?, code: String?): Outcome = when {
        result == "NOT_SENT" -> Outcome.PASSING
        result == "UNKNOWN" -> Outcome.TAKEN
        code in LIMIT -> Outcome.LIMIT
        result != "REJECTED" && result != "REFUSED" -> Outcome.TAKEN
        code in PASSING || code?.startsWith("HTTP_5") == true -> Outcome.PASSING
        else -> Outcome.FINAL
    }
}
