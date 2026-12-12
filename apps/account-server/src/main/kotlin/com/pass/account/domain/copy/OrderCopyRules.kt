package com.pass.account.domain.copy

import java.math.BigDecimal

/**
 * One order whose copy disagrees with broker-virtual (보안 L-28, 03 13-3 `COPY` 전환 조건 ③). [broker] is broker-virtual's line,
 * the value the copy is set to. [missing] = the copy has no row for it. [fields] are names only (`order.<id>.status`).
 */
data class OrderDrift(val broker: OrderLine, val missing: Boolean, val fields: List<String>)

/**
 * The order part of the copy reconcile. broker-virtual is the real ledger (03 0장): when it has closed an order (FILLED,
 * CANCELED, REJECTED — 09 4장) the copy must say the same status and filled quantity. Open orders are left to events: broker-virtual
 * says ACCEPTED where trade says SENDING·PARTIALLY_FILLED·UNKNOWN, so the two cannot be compared until the order ends.
 * Fills (`execution_copy`) are not compared — the screen does not show them and the balance is already reconciled.
 */
object OrderCopyRules {
    /** broker-virtual's closed states; the same names exist in trade's states (05 3장), so they compare directly. */
    val CLOSED = setOf("FILLED", "CANCELED", "REJECTED")

    /** Orders broker-virtual has closed where the copy differs or is missing. [copy] is keyed by order ID. */
    fun drifts(broker: List<OrderLine>, copy: Map<String, OrderLine>): List<OrderDrift> = broker.filter { it.status in CLOSED }.mapNotNull { b ->
        val c = copy[b.orderId] ?: return@mapNotNull OrderDrift(b, true, listOf("order.${b.orderId}.missing"))
        val fields = buildList {
            if (c.status != b.status) add("order.${b.orderId}.status")
            if (!same(c.filledQuantity, b.filledQuantity)) add("order.${b.orderId}.filledQuantity")
        }
        if (fields.isEmpty()) null else OrderDrift(b, false, fields)
    }

    private fun same(a: BigDecimal, b: BigDecimal) = a.compareTo(b) == 0
}
