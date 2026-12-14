package com.pass.strategy.infrastructure.clients

import com.pass.contracts.internal.broker.BrokerAccountsResponse
import com.pass.contracts.internal.market.LeaseSymbol
import com.pass.contracts.internal.market.SubscriptionLeaseRequest
import com.pass.contracts.internal.market.SubscriptionLeaseResponse
import com.pass.contracts.internal.trade.StrategyOrderRequest
import com.pass.contracts.internal.trade.StrategyOrderResult
import com.pass.core.Market
import com.pass.strategy.application.port.MarketLease
import com.pass.strategy.application.port.MarketSessions
import com.pass.strategy.application.port.OrderAnswer
import com.pass.strategy.application.port.StepUpCheck
import com.pass.strategy.application.port.TradeOrders
import com.pass.strategy.application.port.VirtualAccounts
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.InternalFailureKind
import com.pass.support.internalapi.get
import com.pass.support.internalapi.post
import com.pass.support.internalapi.put
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.MDC

/**
 * Calls signed as the strategy's owner (07 A6): the user ID goes into MDC for the one call, so [InternalClients] signs it
 * as `X-Pass-User-Id`. trade then checks the account belongs to that user, exactly as for a screen order.
 */
private fun <T> asUser(userId: String, call: () -> T): T {
    val before = MDC.get(InternalClients.USER_ID_MDC_KEY)
    MDC.put(InternalClients.USER_ID_MDC_KEY, userId)
    try {
        return call()
    } finally {
        if (before == null) MDC.remove(InternalClients.USER_ID_MDC_KEY) else MDC.put(InternalClients.USER_ID_MDC_KEY, before)
    }
}

/** trade `POST /internal/v1/orders` (05 6-6). Never retried: a time-out is UNKNOWN and the order event tells. */
class TradeOrderClient(private val trade: InternalClient) : TradeOrders {
    override fun place(userId: String, request: StrategyOrderRequest): OrderAnswer = try {
        OrderAnswer.Answered(asUser(userId) { trade.post<StrategyOrderResult>("/internal/v1/orders", request) })
    } catch (failure: InternalCallFailure) {
        when {
            failure.kind == InternalFailureKind.NOT_SENT -> OrderAnswer.NotSent
            failure.kind == InternalFailureKind.REJECTED || failure.kind == InternalFailureKind.RATE_LIMITED ->
                OrderAnswer.Refused(failure.status ?: 400, failure.problem?.code)
            else -> OrderAnswer.Unknown
        }
    } catch (_: RuntimeException) {
        OrderAnswer.Unknown
    }
}

/** broker-virtual `GET /internal/v1/broker/accounts` as the owner: the account of [environment] right now (B4 초기화 따라감). */
class VirtualAccountClient(private val broker: InternalClient) : VirtualAccounts {
    override fun accountOf(userId: String, environment: String): String? =
        asUser(userId) { broker.get<BrokerAccountsResponse>("/internal/v1/broker/accounts") }.accounts
            .firstOrNull { it.environment == environment && it.orderEnabled }?.accountId
}

/** market 구독 임대 (04 6.3) as holder `strategy/strategy-server`: the whole list, replaced. */
class MarketLeaseClient(private val market: InternalClient) : MarketLease {
    override fun send(symbols: List<Pair<String, String>>, leaseSeconds: Long): Map<Pair<String, String>, String> =
        market.put<SubscriptionLeaseResponse>(PATH, SubscriptionLeaseRequest(symbols.map { LeaseSymbol(it.first, it.second) }, leaseSeconds))
            .symbols.filter { it.channel == "QUOTE" }.associate { (it.market to it.symbol) to it.mode }

    private companion object {
        const val PATH = "/internal/v1/market/subscriptions/strategy/strategy-server"
    }
}

/** instrument `calendar/now` (03 6.5), cached 30 s; unknown (no answer) = null. */
class InstrumentSessions(private val instrument: InternalClient, private val clock: Clock) : MarketSessions {
    data class Now(val market: String = "", val tradingDay: Boolean = false, val session: String? = null)

    private val cache = ConcurrentHashMap<Market, Pair<Instant, Boolean?>>()

    override fun regularOpen(market: Market): Boolean? {
        if (market.continuous) return true
        val now = clock.instant()
        cache[market]?.takeIf { Duration.between(it.first, now) < Duration.ofSeconds(30) }?.let { return it.second }
        val open = runCatching { instrument.get<Now>("/internal/v1/calendar/now", mapOf("market" to market.calendarName)) }
            .map { it.tradingDay && it.session == "REGULAR" }.getOrNull()
        cache[market] = now to open
        return open
    }
}

/** auth `POST /internal/v1/auth/step-up/consume` as the owner (02 6.2). 409 = not valid; no answer = 503 for the user. */
class AuthStepUpClient(private val auth: InternalClient) : StepUpCheck {
    data class Consume(val token: String, val purpose: String, val target: String)

    override fun consume(userId: String, token: String, strategyId: String): Boolean = try {
        asUser(userId) { auth.post<Map<String, Any?>>("/internal/v1/auth/step-up/consume", Consume(token, "STRATEGY_ENABLE", strategyId)) }
        true
    } catch (failure: InternalCallFailure) {
        if (failure.status == 409) false
        else throw com.pass.strategy.application.StrategyFailure(503, "AUTH_UNAVAILABLE", "비밀번호 확인 서버가 응답하지 않아요. 잠시 뒤 다시 해 주세요.")
    }
}
