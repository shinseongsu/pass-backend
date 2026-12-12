package com.pass.trade.domain

import com.pass.core.OrderStatus
import com.pass.core.OrderStatus.ACCEPTED
import com.pass.core.OrderStatus.CANCELED
import com.pass.core.OrderStatus.CREATED
import com.pass.core.OrderStatus.FILLED
import com.pass.core.OrderStatus.PARTIALLY_FILLED
import com.pass.core.OrderStatus.REJECTED
import com.pass.core.OrderStatus.SENDING
import com.pass.core.OrderStatus.UNKNOWN

/** A transition the table forbids (05 3장 금지 전이). The caller logs `order.transition.conflict` and changes nothing. */
class TransitionRefused(val from: OrderStatus, val to: OrderStatus) : RuntimeException("$from -> $to", null, false, false)

/**
 * Order state machine (05 3장), shared by domestic and overseas. Every allowed move is one `order_event` row and version +1.
 * Nothing goes back to CREATED or SENDING after it left, UNKNOWN is never sent again, and terminal states never move.
 * One addition for virtual accounts: SENDING → CANCELED, when broker-virtual confirms a cancel (e.g. the account was
 * closed) before trade has stored the accept answer — the cancel proves the order existed.
 */
object OrderStateMachine {
    private val allowed: Map<OrderStatus, Set<OrderStatus>> = mapOf(
        CREATED to setOf(SENDING, REJECTED),
        SENDING to setOf(ACCEPTED, REJECTED, UNKNOWN, PARTIALLY_FILLED, FILLED, CANCELED),
        UNKNOWN to setOf(ACCEPTED, CANCELED, REJECTED, PARTIALLY_FILLED, FILLED),
        ACCEPTED to setOf(PARTIALLY_FILLED, FILLED, CANCELED, REJECTED),
        PARTIALLY_FILLED to setOf(PARTIALLY_FILLED, FILLED, CANCELED),
        FILLED to emptySet(),
        CANCELED to emptySet(),
        REJECTED to emptySet(),
    )

    val terminal: Set<OrderStatus> = setOf(FILLED, CANCELED, REJECTED)

    fun allows(from: OrderStatus, to: OrderStatus): Boolean = to in allowed.getValue(from)

    fun check(from: OrderStatus, to: OrderStatus) {
        if (!allows(from, to)) throw TransitionRefused(from, to)
    }
}

/** Why an order was rejected (05 4-1 `reject_kind`). */
object RejectKind {
    const val RISK_REJECTED = "RISK_REJECTED"
    const val RISK_UNAVAILABLE = "RISK_UNAVAILABLE"
    const val KILL_SWITCH = "KILL_SWITCH"
    const val NOT_SENT = "NOT_SENT"
    const val BROKER_REJECTED = "BROKER_REJECTED"
    const val RATE_LIMITED = "RATE_LIMITED"
    const val CONFIRMED_ABSENT = "CONFIRMED_ABSENT"
    const val ABANDONED = "ABANDONED"
}

/** What caused a change (05 4-1 `order_event.cause`). */
enum class Cause { API, BROKER_RESPONSE, EXECUTION, RECOVERY, CONFIRM, MANUAL }
