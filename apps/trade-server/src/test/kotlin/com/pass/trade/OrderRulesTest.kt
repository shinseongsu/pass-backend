package com.pass.trade

import com.pass.core.Market
import com.pass.core.OrderStatus
import com.pass.core.OrderStatus.ACCEPTED
import com.pass.core.OrderStatus.CANCELED
import com.pass.core.OrderStatus.CREATED
import com.pass.core.OrderStatus.FILLED
import com.pass.core.OrderStatus.PARTIALLY_FILLED
import com.pass.core.OrderStatus.REJECTED
import com.pass.core.OrderStatus.SENDING
import com.pass.core.OrderStatus.UNKNOWN
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.trade.application.NewOrderRequest
import com.pass.trade.application.OrderRules
import com.pass.trade.application.TradeFailure
import com.pass.trade.domain.OrderDraft
import com.pass.trade.domain.OrderStateMachine
import com.pass.trade.domain.TradeOrder
import com.pass.trade.domain.TransitionRefused
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** 05 12장 단위: the whole transition table (allowed and forbidden), version +1 per step, fills only add, input checks. */
class OrderRulesTest {
    private val allowed = mapOf(
        CREATED to setOf(SENDING, REJECTED),
        SENDING to setOf(ACCEPTED, REJECTED, UNKNOWN, PARTIALLY_FILLED, FILLED, CANCELED),
        UNKNOWN to setOf(ACCEPTED, CANCELED, REJECTED, PARTIALLY_FILLED, FILLED),
        ACCEPTED to setOf(PARTIALLY_FILLED, FILLED, CANCELED, REJECTED),
        PARTIALLY_FILLED to setOf(PARTIALLY_FILLED, FILLED, CANCELED),
    )

    @Test
    fun `every pair of states is allowed exactly as the table says`() {
        OrderStatus.entries.forEach { from ->
            OrderStatus.entries.forEach { to ->
                assertEquals(to in allowed[from].orEmpty(), OrderStateMachine.allows(from, to), "$from -> $to")
            }
        }
        // The rules that matter most: never back to CREATED or SENDING, UNKNOWN is never sent again, terminal stays terminal.
        OrderStatus.entries.forEach { assertTrue(!OrderStateMachine.allows(it, CREATED) && (it == CREATED || !OrderStateMachine.allows(it, SENDING))) }
        listOf(FILLED, CANCELED, REJECTED).forEach { from -> OrderStatus.entries.forEach { assertTrue(!OrderStateMachine.allows(from, it)) } }
    }

    private fun order() = TradeOrder.create("o", OrderDraft("c1234567", "h", "u", "a", "kr-virtual", Market.DOMESTIC, "005930", "KRX",
        Side.BUY, OrderType.LIMIT, BigDecimal.TEN, BigDecimal("70000"), "KRW", "manual"), null, null)

    @Test
    fun `each step adds one to the version and fills only add up to the quantity`() {
        val order = order()
        assertEquals(1, order.version)
        order.startSending(Instant.EPOCH)
        order.move(UNKNOWN)
        assertTrue(order.everUnknown)
        assertFailsWith<TransitionRefused> { order.move(SENDING) }
        order.fill(BigDecimal("4"), BigDecimal("70000"), "o")
        order.fill(BigDecimal("10"), BigDecimal("69000"), null)
        assertEquals(FILLED, order.status)
        assertEquals(5, order.version)
        assertEquals(BigDecimal("69400.0000"), order.avgFillPrice)
        assertFailsWith<TransitionRefused> { order.cancel("USER_CANCEL") }
    }

    @Test
    fun `only virtual environments, integer quantities and well-formed prices become orders`() {
        listOf("kr-live", "kr-demo", "us-demo", null, "x").forEach {
            assertEquals(403, assertFailsWith<TradeFailure> { OrderRules.environment(it) }.status, "$it")
        }
        val env = OrderRules.environment("kr-virtual")
        val ok = NewOrderRequest("c-0001-abcd", "01a2a0e0-0000-7000-8000-00000000a001", "kr-virtual", "005930", null, "BUY", "LIMIT",
            "10", "70000", "KRW")
        assertEquals("KRX", OrderRules.draft("u", ok, env, "manual").exchange)
        listOf(ok.copy(quantity = "1.5"), ok.copy(quantity = "0"), ok.copy(price = null), ok.copy(price = "70000.5"),
            ok.copy(orderType = "MARKET"), ok.copy(currency = "USD"), ok.copy(symbol = "AAPL"), ok.copy(clientOrderId = "x"))
            .forEach { assertEquals(400, assertFailsWith<TradeFailure> { OrderRules.draft("u", it, env, "manual") }.status, "$it") }
        val us = ok.copy(environment = "us-virtual", symbol = "AAPL", currency = "USD", price = "189.45")
        assertEquals(400, assertFailsWith<TradeFailure> { OrderRules.draft("u", us, OrderRules.environment("us-virtual"), "manual") }.status)
        assertEquals("NASD", OrderRules.draft("u", us.copy(exchangeCode = "NASD"), OrderRules.environment("us-virtual"), "manual").exchange)
    }
}
