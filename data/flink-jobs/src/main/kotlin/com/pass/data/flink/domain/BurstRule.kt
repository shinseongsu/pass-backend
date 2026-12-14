package com.pass.data.flink.domain

/**
 * "N건 이상이 T 안에" alerts of the anomaly job (08 7.1). The key is the broker (UNKNOWN orders) or the strategy
 * (`source` = `strategy:<id>`, its orders).
 */
enum class BurstRule(val type: AlertType, val window: Long, val count: Int) {
    UNKNOWN_ORDERS(AlertType.ORDER_UNKNOWN_BURST, Thresholds.UNKNOWN_WINDOW, Thresholds.UNKNOWN_COUNT),
    STRATEGY_ORDERS(AlertType.STRATEGY_ORDER_BURST, Thresholds.STRATEGY_WINDOW, Thresholds.STRATEGY_COUNT),
    ;

    /** Whether this order event counts for the rule, and under which key. */
    fun keyOf(e: OrderEvent): String? = when (this) {
        UNKNOWN_ORDERS -> e.broker.takeIf { e.status == "UNKNOWN" }
        STRATEGY_ORDERS -> e.source.takeIf { e.status == "CREATED" && it.startsWith("strategy:") }?.removePrefix("strategy:")
    }

    fun subject(key: String) = when (this) {
        UNKNOWN_ORDERS -> AlertSubject(broker = key)
        STRATEGY_ORDERS -> AlertSubject(strategy = key)
    }

    fun fired(key: String, count: Int) = when (this) {
        UNKNOWN_ORDERS -> AlertMessages.unknownBurst(key, count)
        STRATEGY_ORDERS -> AlertMessages.strategyBurst(key, count)
    }

    fun calm(key: String) = when (this) {
        UNKNOWN_ORDERS -> AlertMessages.unknownCalm(key)
        STRATEGY_ORDERS -> AlertMessages.strategyCalm(key)
    }
}
