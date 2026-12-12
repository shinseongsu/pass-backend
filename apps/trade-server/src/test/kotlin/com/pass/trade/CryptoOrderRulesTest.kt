package com.pass.trade

import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.core.OrderStatus
import com.pass.trade.application.NewOrderRequest
import com.pass.trade.application.OrderRules
import com.pass.trade.application.TradeFailure
import com.pass.trade.domain.TradeOrder
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/** 19-d 코인 주문 입력 (C-2 주문 3종, C-6 소수 8자리, C-11 원화 마켓만). */
class CryptoOrderRulesTest {
    private val account = "019b0000-0000-7000-8000-00000000a001"

    private fun request(side: String, type: String, quantity: String? = null, price: String? = null, amount: String? = null, symbol: String = "krw-btc") =
        NewOrderRequest("client-0001", account, "crypto-virtual", symbol, null, side, type, quantity, price, "KRW", amount)

    private fun draft(request: NewOrderRequest) = OrderRules.draft("u", request, OrderRules.environment("crypto-virtual"), "manual")

    @Test
    fun `limit, market buy by amount and market sell are the three coin orders`() {
        val limit = draft(request("BUY", "LIMIT", "0.00012345", "63300000"))
        assertEquals(Market.CRYPTO, limit.market)
        assertEquals("KRW-BTC", limit.symbol)
        assertEquals("UPBIT", limit.exchange)
        assertEquals(BigDecimal("0.00012345"), limit.quantity)
        assertNull(limit.orderAmount)
        val buy = draft(request("BUY", "MARKET", amount = "10000"))
        assertEquals(BigDecimal.ZERO, buy.quantity)
        assertEquals(BigDecimal("10000"), buy.orderAmount)
        assertEquals(BigDecimal("0.5"), draft(request("SELL", "MARKET", "0.5")).quantity)
    }

    @Test
    fun `wrong coin orders are refused with a sentence, never rounded`() {
        listOf(
            request("BUY", "LIMIT", "0.000000001", "63300000"),
            request("BUY", "MARKET", quantity = "0.1"),
            request("BUY", "MARKET"),
            request("SELL", "MARKET", "1", amount = "10000"),
            request("BUY", "LIMIT", "1", "100", symbol = "BTC-ETH"),
            request("BUY", "LIMIT", "1", "100").copy(exchangeCode = "BITHUMB"),
        ).forEach { assertEquals("INVALID_ORDER", assertFailsWith<TradeFailure> { draft(it) }.code) }
    }

    @Test
    fun `an amount order takes its quantity and an 8-decimal average from the fill`() {
        val order = TradeOrder.create("019b0000-0000-7000-8000-000000000001", draft(request("BUY", "MARKET", amount = "10000")), null, null)
        order.startSending(java.time.Instant.EPOCH)
        order.accept(order.id)
        order.fill(BigDecimal("0.33333333"), BigDecimal("30000"), order.id)
        assertEquals(OrderStatus.FILLED, order.status)
        assertEquals(BigDecimal("0.33333333"), order.quantity)
        assertEquals(BigDecimal("30000.00000000"), order.avgFillPrice)
    }

    @Test
    fun `crypto-virtual is an order environment of its own market`() {
        assertEquals(InvestEnvironment.CRYPTO_VIRTUAL, OrderRules.environment("crypto-virtual"))
    }
}
