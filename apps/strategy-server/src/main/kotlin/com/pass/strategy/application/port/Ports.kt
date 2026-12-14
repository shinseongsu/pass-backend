package com.pass.strategy.application.port

import com.pass.contracts.internal.trade.StrategyOrderRequest
import com.pass.contracts.internal.trade.StrategyOrderResult
import com.pass.strategy.domain.SignalLog
import com.pass.strategy.domain.Strategy
import java.time.Instant
import java.time.LocalDate

interface StrategyStore {
    fun find(id: String): Strategy?
    fun ofUser(userId: String): List<Strategy>
    fun countOfUser(userId: String): Int
    fun enabled(): List<Strategy>
    /** Enabled REGULAR_BUY strategies of [market] due on or before [today]. */
    fun dueRegularBuys(market: com.pass.core.Market, today: LocalDate): List<Strategy>
    fun recent(limit: Int): List<Strategy>
    /** Price conditions of (market, symbol) that are not finished (07 A7 권리락일). */
    fun openPriceConditions(market: com.pass.core.Market, symbol: String): List<Strategy>
    /** Saves (insert or update with the optimistic lock); a stale version throws. */
    fun save(strategy: Strategy): Strategy
    fun delete(strategy: Strategy)
}

interface SignalStore {
    fun insert(signal: SignalLog): SignalLog
    fun save(signal: SignalLog): SignalLog
    /**
     * trade's synchronous answer, written only while no order event has been applied yet (`order_version = 0`): the
     * event may arrive over Kafka before the HTTP answer, and a later fact must never be overwritten (실제 실행 2026-12-13).
     */
    fun answer(signalId: String, orderId: String?, result: String, rejectCode: String?)
    fun find(signalId: String): SignalLog?
    fun byClientOrderId(clientOrderId: String): SignalLog?
    fun ofUser(userId: String, strategyId: String?, limit: Int): List<SignalLog>
    fun recent(limit: Int): List<SignalLog>
    /** Signals with a clientOrderId and no order answer yet (sent, then the server stopped). */
    fun unanswered(): List<SignalLog>
    /** Orders sent today (from [since]) per strategy, for the list. */
    fun ordersSince(strategyIds: Collection<String>, since: Instant): Map<String, Int>
    fun deleteOlderThan(before: Instant, limit: Int): Int
}

/** trade's internal order entry (05 6-6). Signed with [userId] = the strategy's owner. */
interface TradeOrders {
    fun place(userId: String, request: StrategyOrderRequest): OrderAnswer
}

sealed interface OrderAnswer {
    data class Answered(val result: StrategyOrderResult) : OrderAnswer
    /** 4xx: trade refused the request itself (nothing was made). */
    data class Refused(val status: Int, val code: String?) : OrderAnswer
    /** Time-out, cut connection or 5xx: never sent again (07 A6); the order event tells. */
    data object Unknown : OrderAnswer
    /** The connection was refused: trade never saw it. */
    data object NotSent : OrderAnswer
}

/** The owner's current virtual account of an environment (broker-virtual, signed with the owner). Null = none. */
interface VirtualAccounts {
    fun accountOf(userId: String, environment: String): String?
}

/** market's 구독 임대 (04 6.3): the whole symbol list, replaced. Answers each symbol's mode (REALTIME, POLLING, REJECTED, PENDING). */
interface MarketLease {
    fun send(symbols: List<Pair<String, String>>, leaseSeconds: Long): Map<Pair<String, String>, String>
}

/** instrument's `calendar/now`: true = regular session now, false = not, null = unknown. */
interface MarketSessions {
    fun regularOpen(market: com.pass.core.Market): Boolean?
}

/** auth's one-time step-up (02 6.2): true once for the user's token for this purpose and strategy. */
interface StepUpCheck {
    fun consume(userId: String, token: String, strategyId: String): Boolean
}

/** 권리락일 (07 A7): split days from `corporate-action.schedule`. */
interface PriceJumpStore {
    fun find(actionId: String): com.pass.strategy.domain.PriceJumpDay?
    fun save(day: com.pass.strategy.domain.PriceJumpDay): com.pass.strategy.domain.PriceJumpDay
    /** Not canceled, jump day within [from]..[to] (any market). */
    fun between(from: LocalDate, to: LocalDate): List<com.pass.strategy.domain.PriceJumpDay>
    /** Not canceled, not settled, jump day on or before [day]. */
    fun unsettled(day: LocalDate): List<com.pass.strategy.domain.PriceJumpDay>
}
