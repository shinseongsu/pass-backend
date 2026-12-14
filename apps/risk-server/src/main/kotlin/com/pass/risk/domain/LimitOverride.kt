package com.pass.risk.domain

import com.pass.core.Market
import java.math.BigDecimal
import java.time.Instant

/** One `risk_limit` row: [value] replaces the setting for [key] in [scope] while [enabled]. */
data class LimitOverride(val scope: String, val key: String, val value: BigDecimal, val enabled: Boolean, val version: Long, val updatedAt: Instant)

/**
 * What an operator may override (02 6.3 `PUT /admin/v1/limits`): the keys [RiskLimits.with] reads, scopes GLOBAL,
 * MARKET:<market> or USER:<userId>. Counts and times are whole numbers of at least 1; amounts and percents are 0 or more
 * with at most four decimals (DECIMAL(20,4)).
 */
object LimitOverrideRules {
    private val wholeKeys = setOf("max_daily_order_count", "quote_max_age_seconds", "abnormal_repeat_count",
        "abnormal_repeat_window_seconds", "snapshot_max_age_minutes")
    val keys: List<String> = listOf("max_order_amount", "max_order_qty", "max_daily_order_count", "max_daily_buy_amount",
        "max_price_deviation_pct", "quote_max_age_seconds", "market_order_buffer_pct", "abnormal_repeat_count",
        "abnormal_repeat_window_seconds", "max_daily_loss", "max_position_weight_pct", "snapshot_max_age_minutes", "min_order_amount")
    private val user = Regex("^USER:[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
    private val max = BigDecimal("9999999999999999")

    fun validScope(scope: String): Boolean =
        scope == "GLOBAL" || Market.entries.any { scope == "MARKET:${it.name}" } || user.matches(scope)

    /** Null when [value] may be stored for [key]; otherwise the refusal code. */
    fun refusal(key: String, value: BigDecimal?): String? = when {
        key !in keys -> "LIMIT_KEY_UNKNOWN"
        value == null -> null
        value.signum() < 0 || value > max || value.stripTrailingZeros().scale() > 4 -> "LIMIT_VALUE_INVALID"
        key in wholeKeys && (value.stripTrailingZeros().scale() > 0 || value < BigDecimal.ONE) -> "LIMIT_VALUE_INVALID"
        else -> null
    }
}
