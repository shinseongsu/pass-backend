package com.pass.strategy.application

import com.pass.contracts.internal.trade.StrategyOrderRequest
import com.pass.contracts.internal.trade.StrategySources
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.core.UuidV7
import com.pass.strategy.application.port.OrderAnswer
import com.pass.strategy.application.port.SignalStore
import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.application.port.TradeOrders
import com.pass.strategy.application.port.VirtualAccounts
import com.pass.strategy.domain.RejectKinds
import com.pass.strategy.domain.SignalKind
import com.pass.strategy.domain.SignalLog
import com.pass.strategy.domain.StopReasons
import com.pass.strategy.domain.Strategy
import io.micrometer.core.instrument.MeterRegistry
import java.math.BigDecimal
import java.time.Instant
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** What to order; the account is found right before sending. */
data class OrderPlan(val side: Side, val type: OrderType, val quantity: BigDecimal?, val price: BigDecimal?, val amount: BigDecimal?)

/**
 * The only class that sends orders (07 A3). Order of steps (07 A6): find the owner's current account → save the signal
 * (with the request, so a restart can send exactly the same again) → trade's internal entry signed with the owner →
 * write the answer. Time-outs are never sent again. A strategy-limit refusal turns that strategy off (07 A7).
 */
@Component
class OrderSubmitter(
    private val trade: TradeOrders,
    private val accounts: VirtualAccounts,
    private val signals: SignalStore,
    private val strategies: StrategyStore,
    private val active: ActiveStrategies,
    private val mapper: JsonMapper,
    private val meters: MeterRegistry,
    private val log: StrategyLog,
    private val clock: java.time.Clock,
) {
    /** The owner's account of the strategy's environment; null after a skip was recorded. */
    fun account(strategy: Strategy, inputs: Map<String, Any?>, quoteAt: Instant?): String? {
        val account = try { accounts.accountOf(strategy.userId, strategy.environment) } catch (_: RuntimeException) {
            skip(strategy, "ACCOUNT_UNAVAILABLE", inputs, quoteAt)
            return null
        }
        if (account == null) skip(strategy, "NO_ACCOUNT", inputs, quoteAt)
        return account
    }

    private val lastSkip = java.util.concurrent.ConcurrentHashMap<Pair<String, String>, Instant>()

    /**
     * Records a judgement that sent nothing. T-16: the same reason of the same strategy is written at most once a minute,
     * so a condition held while blocked does not add a row for every quote.
     */
    fun skip(strategy: Strategy, reason: String, inputs: Map<String, Any?>, quoteAt: Instant?) {
        val now = clock.instant()
        val key = strategy.id to reason
        val before = lastSkip[key]
        if (before != null && before.plusSeconds(60).isAfter(now)) return
        lastSkip[key] = now
        if (lastSkip.size > 10_000) lastSkip.entries.removeIf { it.value.plusSeconds(60).isBefore(now) }
        signals.insert(SignalLog(UuidV7.next().toString(), strategy.id, strategy.userId, SignalKind.SKIP.name, reason,
            mapper.writeValueAsString(inputs), quoteAt, null))
        meters.counter("pass.strategy.signals", "kind", "SKIP", "reason", reason).increment()
        log.info("strategy.signal.skipped", "strategyId" to strategy.id, "userId" to strategy.userId, "reason" to reason)
    }

    /** Saves the signal and sends the order. [clientOrderId] null = a rule signal (`stg-<signal ID>`). */
    fun send(strategy: Strategy, reason: String, plan: OrderPlan, accountId: String, inputs: Map<String, Any?>, quoteAt: Instant?,
             clientOrderId: (String) -> String): SignalLog {
        val signalId = UuidV7.next().toString()
        val coid = clientOrderId(signalId)
        val request = StrategyOrderRequest(coid, accountId, strategy.environment, strategy.symbol, strategy.exchange, plan.side.name,
            plan.type.name, plan.quantity?.toPlainString(), plan.price?.toPlainString(), strategy.market.currency.name,
            plan.amount?.toPlainString(), StrategySources.of(strategy.id))
        val signal = signals.insert(SignalLog(signalId, strategy.id, strategy.userId, plan.side.name, reason,
            mapper.writeValueAsString(inputs + ("order" to request)), quoteAt, coid))
        meters.counter("pass.strategy.signals", "kind", plan.side.name, "reason", reason).increment()
        log.info("strategy.signal.created", "strategyId" to strategy.id, "userId" to strategy.userId, "clientOrderId" to coid,
            "kind" to plan.side.name, "reason" to reason, "environment" to strategy.environment, "symbol" to strategy.symbol)
        return deliver(strategy.userId, signal, request)
    }

    /** Sends [request] (again, after a restart: the same clientOrderId) and records the answer on [signal]. */
    fun deliver(userId: String, signal: SignalLog, request: StrategyOrderRequest): SignalLog {
        log.info("strategy.order.submitted", "strategyId" to signal.strategyId, "userId" to userId, "clientOrderId" to request.clientOrderId)
        val (orderId, result, code) = when (val answer = trade.place(userId, request)) {
            is OrderAnswer.Answered -> Triple(answer.result.orderId, answer.result.status, answer.result.rejectCode)
            is OrderAnswer.Refused -> Triple(null, "REFUSED", answer.code ?: "HTTP_${answer.status}")
            OrderAnswer.Unknown -> Triple(null, "UNKNOWN", null)
            OrderAnswer.NotSent -> Triple(null, "NOT_SENT", null)
        }
        signals.answer(signal.id, orderId, result, code)
        val saved = signals.find(signal.id) ?: signal
        meters.counter("pass.strategy.orders", "result", saved.orderResult ?: "NONE").increment()
        log.info("strategy.order.result", "strategyId" to signal.strategyId, "userId" to userId, "clientOrderId" to request.clientOrderId,
            "result" to saved.orderResult, "code" to saved.rejectCode)
        // T-2 (사용자 결정 2026-12-13): the strategy's own limits and the account's both turn the strategy off.
        if (code in RejectKinds.LIMIT) stop(signal.strategyId, StopReasons.LIMIT_REACHED)
        return saved
    }

    /** Turns a strategy off for [reason] (limit reached, runaway); its owner turns it on again. */
    fun stop(strategyId: String, reason: String) {
        val strategy = strategies.find(strategyId) ?: return
        if (!strategy.enabled) return
        strategy.turnOff(reason)
        runCatching { strategies.save(strategy) }.onFailure { log.warn("strategy.stop.failed", "strategyId" to strategyId, "reason" to reason) }
        active.refresh()
        log.warn("strategy.stopped", "strategyId" to strategyId, "userId" to strategy.userId, "reason" to reason)
    }
}

/** Shared signal inputs: the quote value and where it came from (07 A7 출처 기록). */
fun quoteInputs(quote: LiveQuote?): Map<String, Any?> = if (quote == null) emptyMap() else mapOf(
    "price" to quote.price.toPlainString(), "changeRate" to quote.changeRate?.toPlainString(), "source" to quote.source,
    "tradedAt" to quote.tradedAt.toString())

/** Crypto market buys spend an amount; [Market] decides the decimals of a computed quantity elsewhere. */
fun Market.isCrypto() = this == Market.CRYPTO
