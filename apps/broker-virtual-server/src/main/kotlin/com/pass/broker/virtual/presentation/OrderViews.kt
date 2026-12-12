package com.pass.broker.virtual.presentation

import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.contracts.internal.broker.VirtualOrderView

/** One order as the account screen sees it: the shared contract shape (아키텍처 D-7 ④), the same one account's copy answers. */
object OrderViews {
    fun of(order: VirtualOrder) = VirtualOrderView(order.orderId, order.clientOrderId, order.symbol, order.exchange, order.side.name,
        order.orderType.name, order.quantity.stripTrailingZeros(), order.limitPrice?.stripTrailingZeros(), order.status.name,
        order.rejectCode, order.filledQuantity.stripTrailingZeros(), order.averageFillPrice?.stripTrailingZeros(), order.acceptedAt,
        order.updatedAt, order.orderAmount?.stripTrailingZeros())
}
