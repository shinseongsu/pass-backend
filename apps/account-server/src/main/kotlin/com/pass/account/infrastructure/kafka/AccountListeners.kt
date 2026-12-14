package com.pass.account.infrastructure.kafka

import com.pass.account.application.copy.EventCopyService
import com.pass.account.application.port.ConsumedEvent
import com.pass.account.domain.copy.ExecutionCopy
import com.pass.account.domain.copy.OrderCopy
import com.pass.contracts.event.AccountCorporateActionPayload
import com.pass.contracts.event.AccountResetPayload
import com.pass.contracts.event.AccountTopics
import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.EventEnvelope
import com.pass.contracts.event.ExecutionNotice
import com.pass.contracts.event.ExecutionTopics
import com.pass.contracts.event.TradeOrderPayload
import com.pass.contracts.event.TradeTopics
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.core.Broker
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.UnreadableEvent
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.springframework.kafka.annotation.KafkaListener
import org.springframework.stereotype.Component

private fun consumed(record: ConsumerRecord<String, String?>, e: EventEnvelope<*>) = ConsumedEvent(e.eventId, e.eventType,
    record.topic(), record.partition(), record.offset(), e.aggregateId, e.aggregateVersion, e.occurredAt, e.traceId)

/** Only virtual-account events are copied (03 0장); KIS paths, if ever turned on, are not this copy's business. */
private fun virtual(environment: String?) = InvestEnvironment.fromId(environment)?.virtual == true

/**
 * `trade.order-event` → `order_copy` (03 7.1), group `account.trade.order-event` (01 7.3 이름 규칙, F-2). From the
 * beginning, one record at a time; failures retry then go to the DLQ (AccountCopyConfiguration).
 */
@Component
class OrderEventListener(private val reader: EventReader, private val copies: EventCopyService) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [TradeTopics.ORDER_EVENT], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), TradeTopics.ORDER_EVENT).envelope
        if (!virtual(envelope.environment)) return
        val p = envelope.payload as TradeOrderPayload
        copies.applyOrder(GROUP, consumed(record, envelope), OrderCopy(p.userId, p.orderId, p.accountId, p.clientOrderId, p.market,
            p.exchangeCode, p.symbol, p.side, p.orderType, p.price, p.quantity, p.filledQuantity, p.avgFillPrice, p.currency, p.status,
            p.rejectCode, p.closeReason, p.source, envelope.aggregateVersion, envelope.occurredAt))
    }

    companion object {
        const val GROUP = "account.trade.order-event"
    }
}

/**
 * `broker.execution` → `execution_copy` + balance pulled again (03 7.1), group `account.broker.execution`. broker-virtual
 * sends no `.backfill` topic (F-6): a missed event is caught by the reconcile job. An event without `userId` cannot be
 * routed to a shard and goes to the DLQ.
 */
@Component
class ExecutionEventListener(private val reader: EventReader, private val copies: EventCopyService) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [ExecutionTopics.EXECUTION], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), ExecutionTopics.EXECUTION).envelope
        if (!virtual(envelope.environment)) return
        val p = envelope.payload as BrokerExecutionPayload
        val user = p.userId ?: throw UnreadableEvent("NO_USER_ID")
        val event = consumed(record, envelope)
        val orderId = p.orderId
        if (p.noticeType == ExecutionNotice.FILL && orderId != null && p.executionNo != null && p.fillQuantity != null && p.fillPrice != null) {
            copies.applyFill(GROUP, event, ExecutionCopy(user, orderId, p.executionNo!!, p.accountId, p.market, p.exchange, p.symbol,
                p.side, p.fillQuantity!!, p.fillPrice!!, p.currency, p.filledAt ?: envelope.occurredAt))
        } else {
            copies.applyNotice(GROUP, event, user, p.accountId)
        }
    }

    companion object {
        const val GROUP = "account.broker.execution"
    }
}

/**
 * `broker.account.reset` → the copy moves to the new round (결정 B4), `broker.account.corporate-action` → the balance is read
 * again (09 4.2-2), group `account.broker.account`. From the beginning,
 * like the other copy listeners; the reset answer already moved the copy once, this makes sure (and is idempotent).
 */
@Component
class AccountResetListener(private val reader: EventReader, private val copies: EventCopyService) {
    @KafkaListener(id = GROUP, groupId = GROUP, topics = [AccountTopics.ACCOUNT], properties = ["auto.offset.reset=earliest"])
    fun consume(record: ConsumerRecord<String, String?>) {
        val envelope = reader.read(record.value(), AccountTopics.ACCOUNT).envelope
        if (!virtual(envelope.environment)) return
        // 권리 (09 4.2-2): a dividend or split changed cash or a holding; the copy pulls the balance again like after a cancel.
        (envelope.payload as? AccountCorporateActionPayload)?.let {
            copies.applyNotice(GROUP, consumed(record, envelope), it.userId, it.accountId)
            return
        }
        val p = envelope.payload as AccountResetPayload
        val market = Market.entries.firstOrNull { it.name == p.market } ?: throw UnreadableEvent("UNKNOWN_MARKET")
        val account = BrokerAccountView(p.accountId, Broker.VIRTUAL, p.environment, market, market.currency, true, p.generation, p.resetAt)
        copies.applyReset(GROUP, consumed(record, envelope), p.userId, p.previousAccountId, account)
    }

    companion object {
        const val GROUP = "account.broker.account"
    }
}
