package com.pass.data.flink.domain

/**
 * The steps of one order (08 7.3 broker-quality → `rt.order_quality`), folded from its `trade.order-event`s in
 * version order. A POJO for Flink keyed state. Times are epoch milliseconds, 0 = not reached.
 */
class OrderSteps {
    var orderId: String = ""
    var version: Long = 0
    var broker: String = ""
    var market: String = ""
    var source: String = ""
    var status: String = ""
    var rejectKind: String = ""
    var createdAt: Long = 0
    var sentAt: Long = 0
    var acceptedAt: Long = 0
    var firstFillAt: Long = 0
    var closedAt: Long = 0
    var everUnknown: Boolean = false
    var decided: Boolean = false

    val acceptMillis: Long? get() = if (sentAt > 0 && acceptedAt >= sentAt) acceptedAt - sentAt else null

    /** Applies a newer event; returns the broker decision this event made, or null (older event, or no decision). */
    fun apply(e: OrderEvent): Decision? {
        if (e.version <= version) return null
        if (version == 0L) { orderId = e.orderId; broker = e.broker; market = e.market; source = e.source; createdAt = e.occurredAt }
        version = e.version
        status = e.status
        when (e.status) {
            "SENDING" -> if (sentAt == 0L) sentAt = e.occurredAt
            "ACCEPTED" -> if (acceptedAt == 0L) acceptedAt = e.occurredAt
            "PARTIALLY_FILLED", "FILLED" -> {
                if (firstFillAt == 0L) firstFillAt = e.occurredAt
                if (acceptedAt == 0L) acceptedAt = e.occurredAt
            }
            "UNKNOWN" -> everUnknown = true
            "REJECTED" -> rejectKind = e.rejectKind.orEmpty()
        }
        if (e.status in CLOSED) closedAt = e.occurredAt
        return decision(e)
    }

    /** The first answer about this order (accepted, failed, refused), then each fill once it is complete. */
    private fun decision(e: OrderEvent): Decision? {
        val outcome = when {
            e.status == "FILLED" -> Outcome.FILLED
            decided -> return null
            e.status == "ACCEPTED" || e.status == "PARTIALLY_FILLED" -> Outcome.ACCEPTED
            e.status == "UNKNOWN" -> Outcome.UNKNOWN
            e.status == "REJECTED" && e.rejectKind in BROKER_FAILURES -> Outcome.FAILED
            e.status == "REJECTED" -> Outcome.REFUSED
            else -> return null
        }
        if (outcome != Outcome.FILLED) decided = true
        return Decision(broker, outcome, e.occurredAt, if (outcome == Outcome.ACCEPTED) acceptMillis else null, e.rejectKind)
    }

    companion object {
        val CLOSED = setOf("FILLED", "CANCELED", "REJECTED")
        /** Rejections where the broker side did not take the order (05 4-1 reject_kind). Risk and kill switch are ours. */
        val BROKER_FAILURES = setOf("NOT_SENT", "BROKER_REJECTED", "RATE_LIMITED")
    }
}

enum class Outcome { ACCEPTED, FAILED, UNKNOWN, REFUSED, FILLED }

/** One broker answer, counted per broker and minute (`rt.broker_quality_1m`). */
data class Decision(val broker: String, val outcome: Outcome, val at: Long, val acceptMillis: Long?, val rejectKind: String? = null) {
    /** A REJECTED order of any kind (broker side or ours: risk, kill switch, risk unreachable). */
    val rejected: Boolean get() = outcome == Outcome.FAILED || outcome == Outcome.REFUSED
}
