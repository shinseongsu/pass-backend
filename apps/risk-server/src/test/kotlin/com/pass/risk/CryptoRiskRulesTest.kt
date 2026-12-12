package com.pass.risk

import com.pass.contracts.internal.risk.RiskRejectCodes as Code
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.risk.domain.AccountFacts
import com.pass.risk.domain.CheckFacts
import com.pass.risk.domain.InstrumentFacts
import com.pass.risk.domain.LimitReservation
import com.pass.risk.domain.OrderFacts
import com.pass.risk.domain.QuoteFacts
import com.pass.risk.domain.RiskLimits
import com.pass.risk.domain.RiskRules
import com.pass.risk.domain.TickStep
import com.pass.risk.domain.UsageFacts
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** 19-d 코인 주문 검사: 장 시간 없음(C-3), 최소 5,000원, 가격 검사는 불리한 쪽만(C-8), 금액 주문(C-2). */
class CryptoRiskRulesTest {
    private val now = Instant.parse("2026-12-12T15:30:10Z")
    private val limits = RiskLimits(BigDecimal("1000000"), BigDecimal("9999999999999999"), 50, BigDecimal("5000000"), BigDecimal("5"), 10,
        BigDecimal("5"), minOrderAmountKrw = BigDecimal("5000"), priceDeviationOneSided = true)
    private val quote = QuoteFacts(BigDecimal("63300000"), "KRW", "LIVE", now.minusSeconds(1))

    // Upbit KRW bands around the test prices (instrument V4 seed): 2,000,000원 and above move by 1,000.
    private val upbit = InstrumentFacts.Known(listed = true, halted = false, bands = listOf(
        TickStep(BigDecimal("1000000"), BigDecimal("2000000"), BigDecimal("1000")),
        TickStep(BigDecimal("2000000"), null, BigDecimal("1000"))))
    private val account = AccountFacts(BigDecimal("10000000"), BigDecimal.ZERO, emptyMap(), now.minusSeconds(30), stale = false)

    private fun order(side: Side, type: OrderType, quantity: String, price: String? = null, amount: String? = null) =
        OrderFacts("crypto-virtual", side, type, BigDecimal(quantity), price?.let(::BigDecimal), "KRW", amount?.let(::BigDecimal))

    // The session is "closed" here on purpose: the service passes requireSession = false for coins, so it never matters.
    private fun facts(order: OrderFacts, instrument: InstrumentFacts = upbit) = CheckFacts(order, false, false, quote, BigDecimal.ONE,
        UsageFacts(0, BigDecimal.ZERO), limits, now, requireSession = false, instrument = instrument, account = account, symbol = "KRW-BTC")

    @Test
    fun `the three coin orders pass at any hour`() {
        assertNull(RiskRules.refusal(facts(order(Side.BUY, OrderType.LIMIT, "0.001", "63300000"))))
        assertNull(RiskRules.refusal(facts(order(Side.BUY, OrderType.MARKET, "0", amount = "10000"))))
        assertNull(RiskRules.refusal(facts(order(Side.SELL, OrderType.MARKET, "0.001"))))
    }

    @Test
    fun `orders under 5,000 won are refused`() {
        assertEquals(Code.ORDER_AMOUNT_TOO_SMALL, RiskRules.refusal(facts(order(Side.BUY, OrderType.MARKET, "0", amount = "4999"))))
        // 0.00007 × 63,300,000 = 4,431원
        assertEquals(Code.ORDER_AMOUNT_TOO_SMALL, RiskRules.refusal(facts(order(Side.SELL, OrderType.MARKET, "0.00007"))))
        assertEquals(Code.ORDER_AMOUNT_TOO_SMALL, RiskRules.refusal(facts(order(Side.BUY, OrderType.LIMIT, "0.00007", "63300000"))))
    }

    @Test
    fun `C-8 only the costly side of the 5 percent check refuses`() {
        // A buy 10% below or a sell 10% above the last price may wait; a buy 10% above or a sell 10% below may not.
        assertNull(RiskRules.refusal(facts(order(Side.BUY, OrderType.LIMIT, "0.001", "57000000"))))
        assertNull(RiskRules.refusal(facts(order(Side.SELL, OrderType.LIMIT, "0.001", "69600000"))))
        assertEquals(Code.PRICE_TOO_FAR, RiskRules.refusal(facts(order(Side.BUY, OrderType.LIMIT, "0.001", "69600000"))))
        assertEquals(Code.PRICE_TOO_FAR, RiskRules.refusal(facts(order(Side.SELL, OrderType.LIMIT, "0.001", "57000000"))))
    }

    @Test
    fun `Upbit ticks apply to limits, a delisted pair is refused, the amount is what a market buy holds`() {
        assertEquals(Code.TICK_SIZE_INVALID, RiskRules.refusal(facts(order(Side.BUY, OrderType.LIMIT, "0.001", "63300500"))))
        assertEquals(Code.INSTRUMENT_UNKNOWN, RiskRules.refusal(facts(order(Side.SELL, OrderType.MARKET, "0.001"),
            upbit.copy(listed = false))))
        assertEquals(BigDecimal("10000.0000"), RiskRules.amountKrw(order(Side.BUY, OrderType.MARKET, "0", amount = "10000"),
            quote.price, BigDecimal.ONE, limits))
    }

    @Test
    fun `an amount order's reservation is confirmed whole by its fill`() {
        val reservation = LimitReservation("o", "u", "a", LocalDate.of(2026, 12, 13), "ALL", "KRW-BTC", "BUY", BigDecimal("10000"),
            BigDecimal.ZERO, null)
        val settled = reservation.fill(BigDecimal("0.00015797"), BigDecimal("63300000"), 3)
        assertEquals("CONFIRMED", reservation.status)
        assertEquals(0, (settled.filledKrw + settled.releasedKrw).compareTo(BigDecimal("10000")))
    }
}
