package com.pass.risk.application

import com.pass.core.Market
import com.pass.risk.domain.RiskLimits
import com.pass.risk.domain.StrategyLimits

/**
 * `pass.risk.*` as the services see it. [defaultLimits] are 임시값 until the owner decides (05 14장 8번, 기획 제안 P-09
 * 검토 대기); [provisional] tells the screen to say so. [requireRegularSession] is false only in application-local.yml.
 */
data class RiskSettings(
    val provisional: Boolean,
    val defaultLimits: Map<Market, RiskLimits>,
    val requireRegularSession: Boolean,
    /** 05 6-7 STRATEGY 범위 (11단계): one strategy's limits on one account. */
    val strategyLimits: StrategyLimits,
) {
    fun defaults(market: Market): RiskLimits = defaultLimits[market] ?: error("pass.risk.default-limits.$market is not configured")
}

/** A request that cannot be checked at all (HTTP error). A refusal by the rules is a REJECTED decision instead. */
class RiskRequestRefused(val status: Int, val code: String) : RuntimeException(code, null, false, false)
