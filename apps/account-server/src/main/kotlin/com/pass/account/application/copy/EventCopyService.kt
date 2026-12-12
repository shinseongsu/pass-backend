package com.pass.account.application.copy

import com.pass.account.application.port.ConsumedEvent
import com.pass.account.application.port.CopyStore
import com.pass.account.application.port.ProcessedEvents
import com.pass.account.domain.copy.ExecutionCopy
import com.pass.account.domain.copy.OrderCopy
import com.pass.account.domain.copy.SnapshotSource
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.account.application.stream.CopyChanged
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * Applies `trade.order-event` and `broker.execution` to the copy (03 7.2). Each event is one single-shard transaction:
 * `processed_event` first (the same event twice does nothing), then the copy row with a version check. After a fill the
 * balance is pulled again from broker-virtual, outside the transaction (holdings and cash are broker-virtual's numbers,
 * never recomputed here). An unknown user is bootstrapped first.
 */
@Service
class EventCopyService(
    private val store: CopyStore,
    private val processed: ProcessedEvents,
    private val sync: CopySync,
    private val transactions: TransactionTemplate,
    private val log: CopyLog,
    private val events: ApplicationEventPublisher,
) {
    fun applyOrder(group: String, event: ConsumedEvent, order: OrderCopy) {
        val result = transactions.execute {
            when {
                !processed.firstTime(order.userId, group, event) -> "duplicate"
                !store.applyOrder(order) -> "stale"
                else -> { store.touched(order.userId, order.accountId, event.occurredAt); "applied" }
            }
        }
        log.info("account.event.$result", "topic" to event.topic, "eventId" to event.eventId, "orderId" to order.orderId,
            "aggregateVersion" to event.aggregateVersion, "status" to order.status)
        if (result != "applied") return
        if (store.ledger(order.userId, order.accountId) == null) sync.bootstrap(order.userId)
        events.publishEvent(CopyChanged(order.userId, order.accountId, CopyChanged.Kind.ORDER, order.orderId, order.status))
    }

    fun applyFill(group: String, event: ConsumedEvent, fill: ExecutionCopy) {
        val result = transactions.execute {
            when {
                !processed.firstTime(fill.userId, group, event) -> "duplicate"
                !store.addExecution(fill) -> "duplicate"
                else -> { store.touched(fill.userId, fill.accountId, event.occurredAt); "applied" }
            }
        }
        log.info("account.execution.$result", "topic" to event.topic, "eventId" to event.eventId, "orderId" to fill.orderId,
            "symbol" to fill.symbol)
        if (result != "applied") return
        if (store.ledger(fill.userId, fill.accountId) == null) sync.bootstrap(fill.userId)
        else sync.refresh(fill.userId, fill.accountId, SnapshotSource.EVENT)
    }

    /** `broker.account.reset` (결정 B4): the copy moves to the new round once per event. */
    fun applyReset(group: String, event: ConsumedEvent, userId: String, previousAccountId: String, account: BrokerAccountView) {
        val first = transactions.execute { processed.firstTime(userId, group, event) } == true
        log.info("account.event.${if (first) "applied" else "duplicate"}", "topic" to event.topic, "eventId" to event.eventId,
            "accountId" to account.accountId)
        if (first) sync.newRound(userId, previousAccountId, account)
    }

    /** A cancel or other notice without a fill: nothing to copy but the balance (released cash) changed. */
    fun applyNotice(group: String, event: ConsumedEvent, userId: String, accountId: String) {
        val first = transactions.execute { processed.firstTime(userId, group, event) } == true
        log.info("account.event.${if (first) "applied" else "duplicate"}", "topic" to event.topic, "eventId" to event.eventId)
        if (first && store.ledger(userId, accountId) != null) sync.refresh(userId, accountId, SnapshotSource.EVENT)
    }
}
