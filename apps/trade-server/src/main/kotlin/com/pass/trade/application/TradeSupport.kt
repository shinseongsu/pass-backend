package com.pass.trade.application

import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import org.springframework.stereotype.Component

/** A request that cannot become an order at all (05 6-1 오류 표). Business refusals are REJECTED orders instead. */
class TradeFailure(val status: Int, val code: String, val detail: String) : RuntimeException(code, null, false, false)

/** `pass.trade.*` as the services see it. */
data class TradeSettings(
    /** Wait before the one retry after a certain NOT_SENT (05 6-3: 300 ms). */
    val notSentRetryDelay: Duration,
    /** SENDING or CREATED older than this is recovered by the watch (05 9-0: 60 s). */
    val stuckAfter: Duration,
    /**
     * UNKNOWN with no stored result at broker-virtual after this long is closed as CONFIRMED_ABSENT. For virtual accounts
     * this replaces the broker's end-of-day order list (05 9-1): broker-virtual stores every result by `brokerRequestId`.
     */
    val absentAfter: Duration,
    /**
     * UNKNOWN this long is an operator matter (05 9-1 "30분 attention"). Until notification-server (10단계) it is an ERROR
     * log `order.attention` once per order and the gauge `pass.trade.orders.unknown.overdue`.
     */
    val attentionAfter: Duration = Duration.ofMinutes(30),
)

/** Orders are refused with 503 until the restart recovery has run (05 9-0 1번). */
@Component
class TradeReadiness {
    private val ready = AtomicBoolean(false)

    fun markReady() = ready.set(true)

    fun require() {
        if (!ready.get()) throw TradeFailure(503, "TRADE_NOT_READY", "주문 서버를 준비하는 중입니다. 잠시 후 다시 시도해 주세요.")
    }
}

/**
 * Memory copy of `risk.kill-switch` (05 7-3), for the fast refusal of 6-2 3번 only. The real decision is risk's check,
 * which reads the database, so a late copy can only let risk refuse instead.
 */
@Component
class KillSwitchMirror {
    private val states = ConcurrentHashMap<String, Pair<Long, Boolean>>()

    fun update(scope: String, version: Long, on: Boolean) {
        states.merge(scope, version to on) { old, new -> if (new.first > old.first) new else old }
    }

    fun blocks(source: String): Boolean =
        states["GLOBAL"]?.second == true || (source.startsWith("strategy:") && states["STRATEGIES"]?.second == true)
}
