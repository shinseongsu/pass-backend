package com.pass.account.domain

import com.pass.account.domain.copy.OrderCopyRules
import com.pass.account.domain.copy.OrderLine
import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class OrderCopyRulesTests {
    private val at = Instant.parse("2026-12-10T01:00:00Z")

    private fun line(id: String, status: String, filled: String) = OrderLine(id, "c-$id", "005930", "KRX", "BUY", "LIMIT", BigDecimal(2),
        BigDecimal(70000), status, null, BigDecimal(filled), null, at, at)

    @Test
    fun `closed broker orders win over the copy, open ones are left to events`() {
        val broker = listOf(line("a", "FILLED", "2"), line("b", "CANCELED", "0"), line("c", "ACCEPTED", "0"), line("d", "REJECTED", "0"),
            line("e", "FILLED", "2.0000"))
        val copy = mapOf("a" to line("a", "ACCEPTED", "0"), "c" to line("c", "SENDING", "0"), "d" to line("d", "REJECTED", "0"),
            "e" to line("e", "FILLED", "2"))

        val drifts = OrderCopyRules.drifts(broker, copy)

        assertEquals(listOf("a", "b"), drifts.map { it.broker.orderId })
        assertEquals(listOf("order.a.status", "order.a.filledQuantity"), drifts[0].fields)
        assertEquals(true, drifts[1].missing)
        assertEquals(listOf("order.b.missing"), drifts[1].fields)
    }

    @Test
    fun `a canceled order with a different filled quantity is fixed even when the status matches`() {
        val drifts = OrderCopyRules.drifts(listOf(line("a", "CANCELED", "1")), mapOf("a" to line("a", "CANCELED", "0")))
        assertEquals(listOf("order.a.filledQuantity"), drifts.single().fields)
    }
}
