package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonFormat
import java.math.BigDecimal
import java.time.Instant

/**
 * One order line of a virtual account's screen list (아키텍처 D-7 ④, 7회차): the same shape whether account answers from
 * broker-virtual (`GET /internal/v1/broker/accounts/{id}/orders`, read-mode DIRECT/COMPARE) or from its own copy (COPY).
 * Amounts are plain strings.
 *
 * [status] has two vocabularies, both listed in [Statuses]: broker-virtual knows only what reached it (ACCEPTED, FILLED,
 * CANCELED, REJECTED); the copy holds trade's states (05 3장) and so can also say CREATED, SENDING, PARTIALLY_FILLED,
 * UNKNOWN. Screens must accept every value in [Statuses.ALL]; a value outside it is shown as is.
 */
data class VirtualOrderView(
    val orderId: String,
    val clientOrderId: String,
    val symbol: String,
    val exchange: String?,
    val side: String,
    val orderType: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val quantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val limitPrice: BigDecimal?,
    val status: String,
    val rejectCode: String?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val filledQuantity: BigDecimal,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val averageFillPrice: BigDecimal?,
    val acceptedAt: Instant,
    val updatedAt: Instant,
    /** 19-d C-2: KRW to spend of a crypto market buy; null for other orders. */
    @get:JsonFormat(shape = JsonFormat.Shape.STRING) val orderAmount: BigDecimal? = null,
) {
    object Statuses {
        /** broker-virtual's own (09 4장). */
        val BROKER = setOf("ACCEPTED", "FILLED", "CANCELED", "REJECTED")

        /** trade's (05 3장), seen in the copy. */
        val TRADE = com.pass.core.OrderStatus.entries.map { it.name }.toSet()

        val ALL = BROKER + TRADE
    }
}

/** `{ "orders": [...] }` of the order list. */
data class VirtualOrdersResponse(val orders: List<VirtualOrderView>)
