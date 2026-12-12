package com.pass.broker.virtual.infrastructure.events

import com.pass.broker.virtual.application.port.ExecutionEvents
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.broker.virtual.domain.VirtualFill
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.ExecutionNotice
import com.pass.contracts.event.ExecutionTopics
import com.pass.core.Broker
import com.pass.core.InvestEnvironment
import com.pass.support.kafka.OutboxWriter
import java.time.Clock
import java.time.Instant
import org.springframework.stereotype.Component

/** `broker.execution` (06 7-2) through the outbox: key and aggregate = order ID, version = the order's version (09 7장). */
@Component
class OutboxExecutionEvents(private val outbox: OutboxWriter, private val clock: Clock) : ExecutionEvents {
    override fun filled(order: VirtualOrder, account: VirtualAccount, fill: VirtualFill) =
        send(order, account, ExecutionNotice.FILL, fill.filledAt) {
            it.copy(executionNo = "${order.orderId}:${fill.executionNo}", fillQuantity = fill.quantity, fillPrice = fill.price,
                filledAt = fill.filledAt, fee = fill.fee, tax = fill.tax)
        }

    override fun canceled(order: VirtualOrder, account: VirtualAccount, reason: String) =
        send(order, account, ExecutionNotice.CANCEL_ACCEPTED, clock.instant()) { it.copy(reason = reason) }

    private fun send(order: VirtualOrder, account: VirtualAccount, notice: ExecutionNotice, at: Instant,
                     detail: (BrokerExecutionPayload) -> BrokerExecutionPayload) {
        val payload = detail(BrokerExecutionPayload(Broker.VIRTUAL.name, account.accountId, account.market.name, order.exchange,
            order.orderId, order.clientOrderId, order.orderId, "OURS", notice, null, order.symbol, order.side.name, order.quantity,
            null, null, order.filledQuantity, account.currency.name, null, at, "VIRTUAL", userId = account.userId))
        val environment = InvestEnvironment.virtualFor(account.market).id
        outbox.append(ExecutionTopics.EXECUTION, "virtual-order",
            outbox.envelope(notice.eventType, order.orderId, order.version, payload, at, environment))
    }
}
