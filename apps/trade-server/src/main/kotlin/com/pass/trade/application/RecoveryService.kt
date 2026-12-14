package com.pass.trade.application

import com.pass.core.OrderStatus
import com.pass.trade.application.port.BrokerAnswer
import com.pass.trade.application.port.BrokerGateway
import com.pass.trade.application.port.OrderStore
import com.pass.trade.domain.Cause
import com.pass.trade.domain.RejectKind
import java.time.Clock
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import org.slf4j.MDC
import org.springframework.stereotype.Service

/**
 * Restart recovery and result confirmation (05 9-0, 9-1), never re-sending:
 * - SENDING → UNKNOWN (it may have reached broker-virtual), CREATED → REJECTED(ABANDONED) (it certainly did not).
 * - UNKNOWN → ask broker-virtual for each attempt's stored result (`by-request`). Found: ACCEPTED or REJECTED like a live
 *   answer, later fills come by `broker.execution`. None stored for [TradeSettings.absentAfter]: CONFIRMED_ABSENT.
 * Runs at start (before orders are taken) and on a schedule (infrastructure). In-process for now: the Temporal workflow of
 * 9-1 is not needed for virtual accounts because one query answers it; written in 05 9-1.
 */
@Service
class RecoveryService(
    private val orders: OrderStore,
    private val writer: OrderWriter,
    private val broker: BrokerGateway,
    private val settings: TradeSettings,
    private val log: TradeLog,
    private val clock: Clock,
) {
    /** At start every SENDING and CREATED row is stale by definition; later only those older than [TradeSettings.stuckAfter]. */
    fun recover(startup: Boolean) {
        val before = if (startup) clock.instant().plusSeconds(1) else clock.instant().minus(settings.stuckAfter)
        orders.idsIn(OrderStatus.SENDING, before, BATCH).forEach { id ->
            writer.locked(id) { order ->
                if (order.status == OrderStatus.SENDING && writer.step(order, Cause.RECOVERY) { move(OrderStatus.UNKNOWN) }) {
                    log.warn("order.recovery.sending_to_unknown", "orderId" to id)
                }
            }
        }
        orders.idsIn(OrderStatus.CREATED, before, BATCH).forEach { id ->
            writer.locked(id) { order ->
                if (order.status == OrderStatus.CREATED && writer.step(order, Cause.RECOVERY) { reject(RejectKind.ABANDONED, null) }) {
                    log.warn("order.recovery.created_abandoned", "orderId" to id)
                }
            }
        }
    }

    /** Orders UNKNOWN for longer than [TradeSettings.attentionAfter] at the last pass (gauge `pass.trade.orders.unknown.overdue`). */
    val overdueUnknown = AtomicInteger()
    private val alerted = ConcurrentHashMap.newKeySet<String>()

    fun confirmUnknown() {
        orders.idsIn(OrderStatus.UNKNOWN, clock.instant(), BATCH).forEach { id ->
            try { confirm(id) } catch (failure: RuntimeException) {
                log.warn("wf.confirm.attempt", "orderId" to id, "result" to "failed", "errorClass" to failure.javaClass.simpleName)
            }
        }
        flagOverdue()
    }

    /**
     * 05 9-1: an order still UNKNOWN after 30 minutes needs a person (broker-virtual unreachable that long). One ERROR line
     * per order (searchable `event=order.attention`), never repeated every 5 seconds; the gauge shows how many are waiting.
     */
    private fun flagOverdue() {
        val overdue = orders.idsIn(OrderStatus.UNKNOWN, clock.instant().minus(settings.attentionAfter), BATCH)
        overdueUnknown.set(overdue.size)
        alerted.retainAll(overdue.toSet())
        overdue.filter(alerted::add).forEach { id ->
            log.error("order.attention", "orderId" to id, "reason" to "UNKNOWN_OVERDUE", "toStatus" to OrderStatus.UNKNOWN.name,
                "afterMinutes" to settings.attentionAfter.toMinutes())
        }
    }

    /**
     * An operator's "ask now" (05 6-6 `recheck`, 12단계): the same single [confirm] the 5-second job runs, for one order.
     * Never sends again. Returns the order as it is afterwards (null = no such order).
     */
    fun recheck(orderId: String): com.pass.trade.domain.TradeOrder? {
        val order = orders.find(orderId) ?: return null
        if (order.status == OrderStatus.UNKNOWN) confirm(orderId)
        log.info("order.recheck", "orderId" to orderId, "fromStatus" to order.status.name)
        return orders.find(orderId)
    }

    private fun confirm(orderId: String) {
        val order = orders.find(orderId) ?: return
        if (order.status != OrderStatus.UNKNOWN) return
        // broker-virtual knows the user only from the signed header; this thread has no request, so set it here.
        val answers = MDC.putCloseable("userId", order.userId).use { (1..order.sendAttempts.coerceAtLeast(1)).map { broker.stored(order, it) } }
        val found = answers.firstOrNull { it is BrokerAnswer.Accepted || it is BrokerAnswer.Rejected }
        val since = order.sendingAt ?: order.updatedAt
        val absent = answers.all { it == BrokerAnswer.Absent } && since.isBefore(Instant.now(clock).minus(settings.absentAfter))
        if (found == null && !absent) return log.info("wf.confirm.attempt", "orderId" to orderId, "result" to "pending")
        writer.locked(orderId) { locked ->
            if (locked.status != OrderStatus.UNKNOWN) return@locked
            if (found != null) BrokerResults.apply(writer, locked, found, Cause.CONFIRM)
            else writer.step(locked, Cause.CONFIRM) { reject(RejectKind.CONFIRMED_ABSENT, null) }
            log.info("wf.confirm.resolved", "orderId" to orderId, "toStatus" to locked.status.name)
        }
    }

    private companion object {
        const val BATCH = 200
    }
}
