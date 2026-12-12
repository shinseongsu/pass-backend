package com.pass.broker.virtual

import com.pass.broker.virtual.application.OrderRequestCheck
import com.pass.broker.virtual.application.VirtualRequestRefused
import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertFailsWith
import org.junit.jupiter.api.Assertions.assertTimeoutPreemptively
import java.time.Duration

/** 보안 점검 S-16: values that do not fit DECIMAL(20,4) are refused before any arithmetic on them. */
class OrderBoundsTest {
    private val orderId = "019b0000-0000-7000-8000-000000000001"
    private fun request(quantity: String, price: String?) = BrokerOrderRequest("$orderId:1", "c-1", orderId, "a", "kr-virtual",
        Market.DOMESTIC, "KRX", "005930", Side.BUY, if (price == null) OrderType.MARKET else OrderType.LIMIT, BigDecimal(quantity),
        price?.let(::BigDecimal), "KRW")

    private fun check(quantity: String, price: String?) = OrderRequestCheck.check(request(quantity, price), InvestEnvironment.KR_VIRTUAL)

    @Test
    fun `huge exponents and 17-digit values are refused quickly`() {
        assertTimeoutPreemptively(Duration.ofSeconds(1)) {
            for ((quantity, price) in listOf("1E+999999999" to "1000", "1" to "1E+999999999", "1E+16" to null, "1" to "10000000000000000")) {
                assertFailsWith<VirtualRequestRefused> { check(quantity, price) }
            }
        }
    }

    @Test
    fun `the largest values that fit are still accepted as a shape`() {
        check("9999999999999999", "0.0001")
        check("1", "9999999999999999.9999")
        check("1E+15", null)
    }
}
