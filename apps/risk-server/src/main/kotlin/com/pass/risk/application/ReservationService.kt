package com.pass.risk.application

import com.pass.contracts.event.TradeOrderEventType
import com.pass.contracts.event.TradeOrderPayload
import com.pass.risk.application.port.ConsumedEvent
import com.pass.risk.application.port.ProcessedEvents
import com.pass.risk.application.port.ReservationStore
import com.pass.risk.application.port.UsageStore
import com.pass.risk.domain.Settlement
import com.pass.risk.domain.UsageKey
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/**
 * Confirms and releases reservations from `trade.order-event` (05 6-8 표). One event = one transaction: `processed_event`,
 * the reservation (`FOR UPDATE`, older versions dropped) and the usage rows. UNKNOWN keeps holding (보수적).
 */
@Service
class ReservationService(
    private val processed: ProcessedEvents,
    private val reservations: ReservationStore,
    private val usage: UsageStore,
    private val log: RiskLog,
) {
    @Transactional
    fun apply(group: String, event: ConsumedEvent, payload: TradeOrderPayload) {
        if (!processed.firstTime(group, event)) return
        val reservation = reservations.lock(payload.orderId) ?: return
        if (!reservation.accepts(event.aggregateVersion)) {
            log.info("risk.reservation.stale_event", "orderId" to payload.orderId, "version" to event.aggregateVersion)
            return
        }
        val type = TradeOrderEventType.entries.firstOrNull { it.eventType == event.eventType }
        val settlement: Settlement = when (type) {
            TradeOrderEventType.PARTIALLY_FILLED, TradeOrderEventType.FILLED -> {
                val fill = payload.lastFill
                if (fill == null) { reservation.seen(event.aggregateVersion); return }
                reservation.fill(payload.filledQuantity, fill.price, event.aggregateVersion)
            }
            TradeOrderEventType.REJECTED -> reservation.release(event.aggregateVersion, payload.rejectKind in NOT_SENT_KINDS)
            TradeOrderEventType.CANCELED -> reservation.release(event.aggregateVersion, uncount = false)
            else -> { reservation.seen(event.aggregateVersion); return }
        }
        if (settlement.filledKrw.signum() == 0 && settlement.releasedKrw.signum() == 0 && !settlement.uncount) return
        val keys = reservation.scopes.split(',').map { UsageKey(reservation.accountId, reservation.tradeDate, it) }
        usage.lock(keys).forEach { it.settle(settlement.filledKrw, settlement.releasedKrw, settlement.uncount) }
        log.info(if (settlement.filledKrw.signum() > 0) "risk.reservation.confirm" else "risk.reservation.release",
            "orderId" to payload.orderId, "status" to reservation.status, "version" to event.aggregateVersion)
    }

    private companion object {
        /** The order never left, so it does not count against today's order count either (05 6-8). */
        val NOT_SENT_KINDS = setOf("NOT_SENT", "RISK_UNAVAILABLE", "KILL_SWITCH", "ABANDONED", "RATE_LIMITED")
    }
}
