package com.pass.strategy.application

import com.pass.core.Market
import com.pass.support.logging.field
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

/** A request that cannot be done (HTTP status, code, plain sentence for the screen). */
class StrategyFailure(val status: Int, val code: String, override val message: String) : RuntimeException(message, null, false, false)

/** `pass.strategy.*` as the services see it (07 A, 사용자 결정 E-10·E-11). */
data class StrategySettings(
    val quoteMaxAge: Duration = Duration.ofSeconds(3),
    val maxSignalsPerStrategyMinute: Int = 5,
    val maxSignalsPerUserMinute: Int = 20,
    val maxPerUser: Int = 20,
    val barSize: Duration = Duration.ofMinutes(1),
    val resendWithin: Duration = Duration.ofMinutes(2),
    val regularBuyRequireSession: Boolean = true,
    val leaseSeconds: Long = 60,
    val signalKeep: Duration = Duration.ofDays(365),
    /** T-1: stock price conditions fire only in the regular session (local: off, the fake broker runs on weekends). */
    val priceConditionRequireSession: Boolean = true,
)

/** 07 A11 log events with IDs and codes only; never an account number. */
@Component
class StrategyLog {
    private val log = LoggerFactory.getLogger("strategy")

    fun info(event: String, vararg fields: Pair<String, Any?>) = write(false, event, fields)

    fun warn(event: String, vararg fields: Pair<String, Any?>) = write(true, event, fields)

    private fun write(warn: Boolean, event: String, fields: Array<out Pair<String, Any?>>) {
        var builder = (if (warn) log.atWarn() else log.atInfo()).field("event", event)
        fields.forEach { (key, value) -> if (value != null) builder = builder.field(key, value) }
        builder.log(event)
    }
}

/**
 * `risk.kill-switch` in memory (07 A7 긴급 정지). Until the topic has been read to its end at start-up the state is
 * unknown, and unknown counts as ON: no judgement, no regular buy, no turning on.
 */
@Component
class KillSwitchState {
    private val scopes = ConcurrentHashMap<String, Pair<Long, Boolean>>()
    @Volatile var known: Boolean = false
        protected set

    fun update(scope: String, version: Long, on: Boolean) {
        scopes.merge(scope, version to on) { old, new -> if (new.first > old.first) new else old }
    }

    fun markKnown() { known = true }

    /** True when strategies must stop: unknown, GLOBAL on or STRATEGIES on. */
    fun blocks(): Boolean = !known || scopes["GLOBAL"]?.second == true || scopes["STRATEGIES"]?.second == true
}

/** market.quote symbol for a strategy's lease and matching: overseas use market's 3-letter exchange (04 6.1). */
object QuoteSymbols {
    private val exchanges = mapOf("NASD" to "NAS", "NYSE" to "NYS", "AMEX" to "AMS")

    fun lease(market: Market, exchange: String, symbol: String): String =
        if (market == Market.OVERSEAS) "${exchanges[exchange] ?: exchange}.$symbol" else symbol
}
