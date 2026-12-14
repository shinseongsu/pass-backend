package com.pass.broker.virtual.domain

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 배당 원천징수 (09 4.2-2, 설정 `pass.broker-virtual.dividend-tax.<시장>`). [rate] of the gross is withheld as income tax,
 * plus [localRate] of that tax (국내 지방소득세 = 소득세의 10%). Each part is cut down to [unit] (국내 10원 미만 절사, 미국 1센트).
 * 국내 14% + 지방 1.4% = 15.4%, 미국 15% (한미 조세조약, 국내 추가 징수 없음) — 기본값이며 종합과세·소액부징수는 반영하지 않는다.
 */
data class DividendTax(val rate: BigDecimal, val localRate: BigDecimal, val unit: BigDecimal) {
    fun of(gross: BigDecimal): BigDecimal {
        val income = CorporateActionRules.down(gross * rate, unit)
        return income + CorporateActionRules.down(income * localRate, unit)
    }
}

/** What a dividend gives one account: [gross] = holding × cash per share (cut to [cashUnit]), [tax] withheld, [net] paid in. */
data class DividendAmounts(val gross: BigDecimal, val tax: BigDecimal, val net: BigDecimal)

/** What a split does to one holding (09 4.2-2). [fraction] shares under one become [fractionCash]. */
data class SplitResult(val quantityAfter: BigDecimal, val averagePriceAfter: BigDecimal, val fraction: BigDecimal, val fractionCash: BigDecimal)

/**
 * The arithmetic of corporate actions in a virtual account (아키텍처 F-11). Deterministic, so a hand calculation can check
 * every line: amounts are cut down (never rounded up) to the currency's unit, the average price keeps 4 places HALF_UP like
 * fills do ([Position.bought]).
 */
object CorporateActionRules {
    fun dividend(quantity: BigDecimal, cashPerShare: BigDecimal, cashUnit: BigDecimal, tax: DividendTax): DividendAmounts {
        require(quantity.signum() > 0 && cashPerShare.signum() > 0)
        val gross = down(quantity * cashPerShare, cashUnit)
        val withheld = tax.of(gross).min(gross)
        return DividendAmounts(gross, withheld, gross - withheld)
    }

    /**
     * [ratioFrom] old shares become [ratioTo] new ones. Whole shares stay ([shareScale] 0 for stocks); the rest is paid in
     * cash at the new average price (취득가 기준 — 실제 증권사는 신주 상장일 종가 등으로 정산하며 이것은 사용자 결정 대기 기본안), so
     * the holding's cost does not change except for that cashed part. A holding smaller than one new share becomes all cash.
     */
    fun split(quantity: BigDecimal, averagePrice: BigDecimal, ratioFrom: BigDecimal, ratioTo: BigDecimal, shareScale: Int,
              cashUnit: BigDecimal): SplitResult {
        require(quantity.signum() > 0 && ratioFrom.signum() > 0 && ratioTo.signum() > 0)
        val exact = (quantity * ratioTo).divide(ratioFrom, 10, RoundingMode.DOWN)
        val whole = exact.setScale(shareScale, RoundingMode.DOWN)
        val fraction = exact - whole
        val exactAverage = (averagePrice * ratioFrom).divide(ratioTo, 10, RoundingMode.HALF_UP)
        val cash = down(fraction * exactAverage, cashUnit)
        return SplitResult(whole, exactAverage.setScale(4, RoundingMode.HALF_UP), fraction.stripTrailingZeros(), cash)
    }

    /** [value] cut down to a multiple of [unit] (10원, 1원, 0.01달러). */
    fun down(value: BigDecimal, unit: BigDecimal): BigDecimal =
        value.divide(unit, 0, RoundingMode.DOWN).multiply(unit).setScale(maxOf(unit.stripTrailingZeros().scale(), 0))
}
