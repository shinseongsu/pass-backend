package com.pass.trade

import com.pass.trade.application.NewOrderRequest
import com.pass.trade.application.OrderRules
import com.pass.trade.application.TradeFailure
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import org.junit.jupiter.api.function.ThrowingSupplier

/**
 * 보안 점검 5회차 S-19: `"1E+30000000"` is a few characters of JSON but `setScale(0)`/`toPlainString()` on it take
 * seconds to minutes and gigabytes. The screen's order must be refused from the digit count alone, before any arithmetic,
 * with the same "16 digits before the point" bound as the DECIMAL(20,4) columns (and broker-virtual, S-16).
 */
class OrderBoundsTest {
    private val kr = OrderRules.environment("kr-virtual")
    private val us = OrderRules.environment("us-virtual")
    private val ok = NewOrderRequest("c-0001-abcd", "01a2a0e0-0000-7000-8000-00000000a001", "kr-virtual", "005930", null, "BUY",
        "LIMIT", "10", "70000", "KRW")
    private val usOk = ok.copy(environment = "us-virtual", symbol = "AAPL", exchangeCode = "NASD", price = "189.45", currency = "USD")

    @Test
    fun `an enormous quantity or price is refused at once, not computed`() {
        val huge = listOf(ok.copy(quantity = "1E+30000000") to kr, ok.copy(price = "1E+30000000") to kr,
            usOk.copy(price = "1E+30000000") to us, ok.copy(quantity = "12345678901234567") to kr,
            ok.copy(price = "12345678901234567") to kr)
        huge.forEach { (request, environment) ->
            val failure = assertTimeoutPreemptively(Duration.ofSeconds(1), ThrowingSupplier {
                assertFailsWith<TradeFailure> { OrderRules.draft("u", request, environment, "manual") }
            })
            assertEquals(400, failure.status, "$request")
        }
    }

    @Test
    fun `sixteen digits before the point still pass`() {
        val draft = OrderRules.draft("u", ok.copy(quantity = "1234567890123456", price = "1E+15"), kr, "manual")
        assertEquals("1234567890123456", draft.quantity.toPlainString())
        assertEquals("1000000000000000", draft.price!!.toPlainString())
        assertEquals("9999999999999999.9999", OrderRules.draft("u", usOk.copy(price = "9999999999999999.9999"), us, "manual").price!!.toPlainString())
    }
}
