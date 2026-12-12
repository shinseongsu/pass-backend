package com.pass.trade.infrastructure.events

import com.pass.contracts.event.TradeLastFill
import com.pass.contracts.event.TradeOrderEventType
import com.pass.contracts.event.TradeOrderPayload
import com.pass.contracts.event.TradeTopics
import com.pass.core.OrderStatus
import com.pass.support.kafka.OutboxWriter
import com.pass.support.persistence.PersistenceClock
import com.pass.trade.application.port.FillNote
import com.pass.trade.application.port.OrderEvents
import com.pass.trade.domain.Cause
import com.pass.trade.domain.TradeOrder
import java.sql.Timestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import tools.jackson.databind.json.JsonMapper

/**
 * One `order_event` row and one `trade.order-event` outbox row per version (05 7-1), in the order's transaction. Key and
 * aggregate = order ID, `aggregateVersion` = order version; the event ID is the `order_event` ID.
 */
@Component
class OutboxOrderEvents(private val outbox: OutboxWriter, private val jdbc: JdbcClient, private val mapper: JsonMapper) : OrderEvents {
    override fun record(order: TradeOrder, from: OrderStatus?, cause: Cause, lastFill: FillNote?, attention: String?) {
        val type = if (attention != null) TradeOrderEventType.ATTENTION_REQUIRED else TradeOrderEventType.valueOf(order.status.name)
        val payload = TradeOrderPayload(order.id, order.clientOrderId, order.kind, null, order.userId, order.accountId, order.market.name,
            order.broker, order.symbol, order.exchange, order.side.name, order.orderType.name, order.quantity, order.price, order.currency,
            from?.name, order.status.name, cause.name, order.brokerOrderNo, order.filledQuantity, order.avgFillPrice, order.remaining,
            lastFill?.let { TradeLastFill(it.executionNo, it.quantity, it.price, it.executedAt) }, order.rejectKind, order.rejectCode,
            order.closeReason, order.source, attention, order.orderAmount)
        val envelope = outbox.envelope(type.eventType, order.id, order.version, payload, environment = order.environment)
        val now = Timestamp.from(PersistenceClock.now())
        jdbc.sql(
            """
            INSERT INTO order_event (id, order_id, version, event_type, from_status, to_status, cause, detail, trace_id, created_at, updated_at)
            VALUES (:id, :orderId, :version, :type, :from, :to, :cause, :detail, :traceId, :now, :now)
            """.trimIndent(),
        ).param("id", envelope.eventId).param("orderId", order.id).param("version", order.version).param("type", type.eventType)
            .param("from", from?.name).param("to", order.status.name).param("cause", cause.name)
            .param("detail", mapper.writeValueAsString(mapOf("rejectKind" to order.rejectKind, "rejectCode" to order.rejectCode,
                "executionNo" to lastFill?.executionNo, "attention" to attention)))
            .param("traceId", envelope.traceId).param("now", now).update()
        outbox.append(TradeTopics.ORDER_EVENT, "order", envelope)
    }
}
