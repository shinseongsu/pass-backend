package com.pass.broker.virtual.application

import com.pass.broker.virtual.domain.DividendTax
import com.pass.core.Market
import java.math.BigDecimal

/**
 * 권리 반영 규칙 (09 4.2-2, 설정 `pass.broker-virtual.corporate-action`). [tax]: 배당 원천징수 per market. Cash is cut to
 * 1원 / 1센트, shares to whole shares ([shareScale] 0) — stocks only; coins have no corporate actions here.
 */
data class CorporateActionSettings(val tax: Map<Market, DividendTax>, val shareScale: Int = 0) {
    fun taxOf(market: Market): DividendTax = tax[market] ?: DividendTax(BigDecimal.ZERO, BigDecimal.ZERO, cashUnit(market))

    fun cashUnit(market: Market): BigDecimal = if (market.currency.name == "KRW") BigDecimal.ONE else BigDecimal("0.01")

    companion object {
        val MARKETS = setOf(Market.DOMESTIC, Market.OVERSEAS)
    }
}
