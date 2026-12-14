package com.pass.broker.virtual

import com.pass.broker.virtual.domain.CorporateActionRules
import com.pass.broker.virtual.domain.DividendTax
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import org.assertj.core.api.Assertions.assertThat

/** 09 4.2-2 arithmetic, each line checked by hand. */
class CorporateActionRulesTest {
    private val korea = DividendTax(BigDecimal("0.14"), BigDecimal("0.1"), BigDecimal("10"))
    private val us = DividendTax(BigDecimal("0.15"), BigDecimal.ZERO, BigDecimal("0.01"))

    @Test
    fun `korean dividends withhold 14 percent plus a tenth of it, each cut below 10 won`() {
        // 10 × 361 = 3,610 → 505.4 → 500, 50 → 50
        val a = CorporateActionRules.dividend(BigDecimal("10"), BigDecimal("361"), BigDecimal.ONE, korea)
        assertEquals(Triple("3610", "550", "3060"), Triple(a.gross.toPlainString(), a.tax.toPlainString(), a.net.toPlainString()))
        // 3 × 50 = 150 → 21 → 20, 2 → 0
        val small = CorporateActionRules.dividend(BigDecimal("3"), BigDecimal("50"), BigDecimal.ONE, korea)
        assertThat(small.tax).isEqualByComparingTo("20")
        assertThat(small.net).isEqualByComparingTo("130")
    }

    @Test
    fun `us dividends withhold 15 percent in cents, cut down`() {
        // 7 × 0.26 = 1.82 → 0.273 → 0.27; net 1.55
        val a = CorporateActionRules.dividend(BigDecimal("7"), BigDecimal("0.26"), BigDecimal("0.01"), us)
        assertThat(a.gross).isEqualByComparingTo("1.82")
        assertThat(a.tax).isEqualByComparingTo("0.27")
        assertThat(a.net).isEqualByComparingTo("1.55")
    }

    @Test
    fun `splits keep whole shares and pay the rest at the new average price`() {
        val split = CorporateActionRules.split(BigDecimal("10"), BigDecimal("70000"), BigDecimal.ONE, BigDecimal("50"), 0, BigDecimal.ONE)
        assertThat(split.quantityAfter).isEqualByComparingTo("500")
        assertThat(split.averagePriceAfter).isEqualByComparingTo("1400")
        assertThat(split.fractionCash).isEqualByComparingTo("0")
        // 3-for-2 on 5 shares: 7.5 → 7, 0.5 × (100 × 2 / 3 = 66.666...) = 33.33 → 33원
        val odd = CorporateActionRules.split(BigDecimal("5"), BigDecimal("100"), BigDecimal("2"), BigDecimal("3"), 0, BigDecimal.ONE)
        assertThat(odd.quantityAfter).isEqualByComparingTo("7")
        assertThat(odd.averagePriceAfter).isEqualByComparingTo("66.6667")
        assertThat(odd.fractionCash).isEqualByComparingTo("33")
        // 1-for-10 reverse on 4 shares: nothing whole is left, 0.4 × 1,000 = 400
        val gone = CorporateActionRules.split(BigDecimal("4"), BigDecimal("100"), BigDecimal("10"), BigDecimal.ONE, 0, BigDecimal.ONE)
        assertThat(gone.quantityAfter).isEqualByComparingTo("0")
        assertThat(gone.fractionCash).isEqualByComparingTo("400")
    }
}
