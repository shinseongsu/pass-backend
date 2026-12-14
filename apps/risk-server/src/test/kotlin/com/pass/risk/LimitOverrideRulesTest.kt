package com.pass.risk

import com.pass.risk.domain.LimitOverrideRules
import com.pass.risk.domain.RiskLimits
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LimitOverrideRulesTest {
    @Test
    fun `scopes are GLOBAL, a known market or a user ID`() {
        listOf("GLOBAL", "MARKET:DOMESTIC", "MARKET:CRYPTO", "USER:01a2b0e0-0000-7000-8000-0000000000d1").forEach {
            assertEquals(true, LimitOverrideRules.validScope(it), it)
        }
        listOf("", "MARKET:MOON", "USER:bob", "USER:01A2B0E0-0000-7000-8000-0000000000D1", "global").forEach {
            assertEquals(false, LimitOverrideRules.validScope(it), it)
        }
    }

    @Test
    fun `values are checked per key and every key is one the limits read`() {
        assertNull(LimitOverrideRules.refusal("max_order_amount", BigDecimal("500000.5")))
        assertNull(LimitOverrideRules.refusal("max_order_amount", null))
        assertEquals("LIMIT_KEY_UNKNOWN", LimitOverrideRules.refusal("maxOrderAmount", BigDecimal.ONE))
        assertEquals("LIMIT_VALUE_INVALID", LimitOverrideRules.refusal("max_order_amount", BigDecimal("-1")))
        assertEquals("LIMIT_VALUE_INVALID", LimitOverrideRules.refusal("max_order_amount", BigDecimal("1.00001")))
        assertEquals("LIMIT_VALUE_INVALID", LimitOverrideRules.refusal("max_daily_order_count", BigDecimal("2.5")))
        assertEquals("LIMIT_VALUE_INVALID", LimitOverrideRules.refusal("quote_max_age_seconds", BigDecimal.ZERO))
        assertNull(LimitOverrideRules.refusal("max_daily_order_count", BigDecimal("20.000")))
        val base = RiskLimits(BigDecimal.ONE, BigDecimal.ONE, 1, BigDecimal.ONE, BigDecimal.ONE, 1, BigDecimal.ONE)
        LimitOverrideRules.keys.forEach { key -> assertEquals(false, base.with(key, BigDecimal("7")) == base, "$key is not read by RiskLimits.with") }
    }
}
