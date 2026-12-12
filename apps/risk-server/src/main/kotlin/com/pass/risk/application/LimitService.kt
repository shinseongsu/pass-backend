package com.pass.risk.application

import com.pass.core.Market
import com.pass.risk.application.port.LimitOverrides
import com.pass.risk.domain.RiskLimits
import org.springframework.stereotype.Service

/** The limits that apply to one user in one market: settings, then GLOBAL, MARKET:<market>, USER:<userId> rows. */
@Service
class LimitService(private val settings: RiskSettings, private val overrides: LimitOverrides) {
    fun effective(userId: String, market: Market): RiskLimits =
        overrides.of(listOf("GLOBAL", "MARKET:$market", "USER:$userId"))
            .fold(settings.defaults(market)) { limits, (key, value) -> limits.with(key, value) }
}
