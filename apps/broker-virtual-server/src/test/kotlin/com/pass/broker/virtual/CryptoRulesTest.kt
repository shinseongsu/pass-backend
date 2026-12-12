package com.pass.broker.virtual

import com.pass.broker.virtual.application.OrderRequestCheck
import com.pass.broker.virtual.application.VirtualRequestRefused
import com.pass.broker.virtual.application.VirtualSettings
import com.pass.broker.virtual.domain.AmountFill
import com.pass.broker.virtual.domain.FeeSchedule
import com.pass.broker.virtual.domain.OrderTicket
import com.pass.broker.virtual.domain.Position
import com.pass.broker.virtual.domain.PositionKey
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** 19-d 코인 가상 매매 규칙 (기획 `코인-가상매매-규칙.md`, 사용자 채택 2026-12-12). */
class CryptoRulesTest {
    private val orderId = "019b0000-0000-7000-8000-000000000001"

    private fun request(side: Side, type: OrderType, quantity: String, price: String? = null, amount: String? = null, symbol: String = "KRW-BTC") =
        BrokerOrderRequest("$orderId:1", "c-1", orderId, "a", "crypto-virtual", Market.CRYPTO, "UPBIT", symbol, side, type,
            BigDecimal(quantity), price?.let(::BigDecimal), "KRW", amount?.let(::BigDecimal))

    private fun check(request: BrokerOrderRequest) = OrderRequestCheck.check(request, InvestEnvironment.CRYPTO_VIRTUAL)

    @Test
    fun `C-2 the three coin order shapes are accepted, quantities and prices to 8 decimals`() {
        check(request(Side.BUY, OrderType.LIMIT, "0.00012345", "63300000"))
        check(request(Side.BUY, OrderType.MARKET, "0", amount = "10000"))
        check(request(Side.SELL, OrderType.MARKET, "0.5"))
        check(request(Side.SELL, OrderType.LIMIT, "1", "0.00000001", symbol = "KRW-SHIB"))
    }

    @Test
    fun `C-2 C-6 C-11 malformed coin orders are refused, never rounded`() {
        listOf(
            request(Side.BUY, OrderType.LIMIT, "0.000000001", "63300000"), // 9 decimals
            request(Side.BUY, OrderType.MARKET, "0.1"), // a market buy names an amount, not a quantity
            request(Side.BUY, OrderType.MARKET, "0", amount = "0"),
            request(Side.SELL, OrderType.MARKET, "1", amount = "10000"), // only a market buy has an amount
            request(Side.BUY, OrderType.LIMIT, "1", "100", symbol = "BTC-ETH"), // KRW market only
        ).forEach { assertFailsWith<VirtualRequestRefused> { check(it) } }
        val wrongExchange = request(Side.SELL, OrderType.MARKET, "1").copy(exchange = "KRX")
        assertFailsWith<VirtualRequestRefused> { check(wrongExchange) }
    }

    @Test
    fun `the amount joins the idempotency hash only when present`() {
        val byAmount = request(Side.BUY, OrderType.MARKET, "0", amount = "10000")
        assertTrue(OrderRequestCheck.byAmount(byAmount))
        assertFalse(OrderRequestCheck.hash(byAmount) == OrderRequestCheck.hash(byAmount.copy(orderAmount = BigDecimal("10001"))))
    }

    @Test
    fun `C-2 Upbit FAQ - 10,000 won at 30,000 buys 0_33333333, the rest stays in the account`() {
        val quantity = AmountFill.quantity(BigDecimal("10000"), BigDecimal("30000"))!!
        assertEquals(BigDecimal("0.33333333"), quantity)
        assertEquals(BigDecimal("9999.99990000"), AmountFill.value(quantity, BigDecimal("30000")))
        assertNull(AmountFill.quantity(BigDecimal("0.00000001"), BigDecimal("63300000")))
    }

    @Test
    fun `C-5 C-6 coin fees keep 8 decimals, holds include the fee and round up`() {
        val fees = FeeSchedule(BigDecimal("0.0005"), BigDecimal.ZERO, 8)
        // Upbit get-order example: 0.0001 BTC × 155,772,000 = 15,577.2원, reserved_fee 7.7886, locked 15,584.9886 (기획 1-6)
        assertEquals(BigDecimal("15584.98860000"), fees.buyHold(BigDecimal("155772000"), BigDecimal("0.0001"), BigDecimal.ZERO, "KRW"))
        assertEquals(BigDecimal("7.78860000"), fees.fee(BigDecimal("15577.2"), "KRW"))
        assertEquals(BigDecimal("10005.00000000"), fees.amountHold(BigDecimal("10000"), "KRW"))
    }

    @Test
    fun `an amount order gets its quantity at the fill, the average keeps 8 decimals`() {
        val ticket = OrderTicket(orderId, "$orderId:1", "c-1", "h", "a", Side.BUY, OrderType.MARKET, "KRW-BTC", "UPBIT", BigDecimal.ZERO, null,
            LocalDate.of(2026, 12, 12), Instant.EPOCH, null, BigDecimal("10000"))
        val order = VirtualOrder.accept(ticket)
        assertTrue(order.byAmount)
        order.fill(BigDecimal("30000"), BigDecimal("0.33333333"))
        assertEquals(BigDecimal("0.33333333"), order.quantity)
        assertEquals(BigDecimal("0.33333333"), order.filledQuantity)
        val position = Position(PositionKey("a", "KRW-BTC"), "UPBIT")
        position.bought(BigDecimal("0.1"), BigDecimal("63300000"), 8)
        position.bought(BigDecimal("0.00000003"), BigDecimal("63300001"), 8)
        assertEquals(8, position.averagePrice.scale())
    }

    @Test
    fun `C-3 C-4 coins have no session and fill on Upbit prices only`() {
        val settings = VirtualSettings(false, emptyMap(), emptyMap(), "IMMEDIATE", BigDecimal("0.05"), Duration.ofSeconds(10), true,
            fillSources = mapOf(Market.CRYPTO to setOf("UPBIT")))
        assertFalse(settings.sessionBound(Market.CRYPTO))
        assertTrue(settings.sessionBound(Market.DOMESTIC))
        assertTrue(settings.fills(Market.CRYPTO, "UPBIT"))
        assertFalse(settings.fills(Market.CRYPTO, "BITHUMB"))
        assertFalse(settings.fills(Market.CRYPTO, null))
        assertTrue(settings.fills(Market.DOMESTIC, "KIS"))
    }
}
