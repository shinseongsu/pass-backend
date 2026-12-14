package com.pass.strategy.application

import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.ParamsInput
import com.pass.strategy.domain.RuleGate
import com.pass.strategy.domain.Strategy
import com.pass.strategy.domain.StrategyParams
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/** A turned-on strategy with its checked settings, as the quote judge sees it. */
data class Armed(val strategy: Strategy, val params: StrategyParams)

/**
 * Turned-on strategies by (market, symbol), read from the database every few seconds and after every change (07 A7).
 * Kept in memory with per-rule state: whether the conditions held at the last bar and when it last ordered (cooldown).
 */
@Component
class ActiveStrategies(private val store: StrategyStore, private val mapper: JsonMapper, private val log: StrategyLog) {
    @Volatile private var bySymbol: Map<Pair<String, String>, List<Armed>> = emptyMap()
    @Volatile var all: List<Armed> = emptyList()
        protected set
    private val gates = ConcurrentHashMap<String, RuleGate>()

    @Synchronized
    fun refresh() {
        val armed = store.enabled().mapNotNull { strategy ->
            runCatching { Armed(strategy, StrategyParams.of(strategy.kind, strategy.market, mapper.readValue(strategy.params, ParamsInput::class.java))) }
                .onFailure { log.warn("strategy.params.unreadable", "strategyId" to strategy.id) }.getOrNull()
        }
        all = armed
        bySymbol = armed.groupBy { it.strategy.market.name to it.strategy.symbol }
        val ids = armed.map { it.strategy.id }.toSet()
        gates.keys.retainAll(ids)
    }

    fun on(market: String, symbol: String): List<Armed> = bySymbol[market to symbol].orEmpty()

    /** [RuleGate] of the strategy (07 A4-1: "안 맞음 → 맞음" only, then the cooldown); true when it orders now. */
    fun fire(strategyId: String, matched: Boolean, now: Instant, cooldownMinutes: Long): Boolean {
        val gate = gates.computeIfAbsent(strategyId) { RuleGate() }
        return synchronized(gate) { gate.fire(matched, now, cooldownMinutes) }
    }
}

/**
 * 폭주 (사용자 결정 E-10): more than [StrategySettings.maxSignalsPerStrategyMinute] order signals of one strategy in a
 * minute turns it off; more than [StrategySettings.maxSignalsPerUserMinute] of one user's strategies skips the rest.
 */
@Component
class RunawayGuard(private val settings: StrategySettings) {
    enum class Verdict { OK, STRATEGY_RUNAWAY, USER_RATE_LIMITED }

    private val byStrategy = ConcurrentHashMap<String, ArrayDeque<Instant>>()
    private val byUser = ConcurrentHashMap<String, ArrayDeque<Instant>>()

    fun check(strategyId: String, userId: String, now: Instant): Verdict {
        val strategy = byStrategy.computeIfAbsent(strategyId) { ArrayDeque() }
        val user = byUser.computeIfAbsent(userId) { ArrayDeque() }
        synchronized(user) {
            synchronized(strategy) {
                listOf(strategy, user).forEach { times -> while (times.firstOrNull()?.isBefore(now.minusSeconds(60)) == true) times.removeFirst() }
                if (strategy.size >= settings.maxSignalsPerStrategyMinute) return Verdict.STRATEGY_RUNAWAY
                if (user.size >= settings.maxSignalsPerUserMinute) return Verdict.USER_RATE_LIMITED
                strategy.addLast(now)
                user.addLast(now)
                return Verdict.OK
            }
        }
    }
}

/**
 * T-4: what market answered for each leased symbol (04 6.3 mode), so the list can say a strategy is not getting quotes.
 * Symbols left out of the lease (over market's 200) count as REJECTED. Coins need no lease (broker-upbit sends all).
 */
@Component
class LeaseModes {
    @Volatile private var modes: Map<Pair<String, String>, String> = emptyMap()

    fun replace(answer: Map<Pair<String, String>, String>, leftOut: List<Pair<String, String>>) {
        modes = answer + leftOut.associateWith { "REJECTED" }
    }

    /** LIVE (realtime or polling), LIMITED (refused by the subscription limit), or null (unknown, waiting, coin). */
    fun quoteState(market: com.pass.core.Market, exchange: String, symbol: String): String? {
        if (market.continuous) return null
        return when (modes[market.name to QuoteSymbols.lease(market, exchange, symbol)]) {
            "REALTIME", "POLLING" -> "LIVE"
            "REJECTED" -> "LIMITED"
            else -> null
        }
    }
}
