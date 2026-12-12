package com.pass.broker.virtual.application

import com.pass.broker.virtual.application.port.AccountStore
import com.pass.broker.virtual.application.port.OrderStore
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.broker.virtual.domain.VirtualOrderStatus
import com.pass.contracts.internal.broker.BrokerCancelRequest
import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.contracts.internal.broker.BrokerOrderResult
import com.pass.contracts.internal.broker.BrokerOrderState
import com.pass.contracts.internal.broker.BrokerOutcome
import com.pass.core.Broker
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * Orders from trade-server (09 6.2). `brokerRequestId` makes every call safe to repeat: a stored order is answered again
 * with `replayed=true` and nothing changes. Two identical calls at the same moment: the unique key lets one insert win,
 * the other reads the winner's row. The user is the signed `X-Pass-User-Id`, required for every call.
 */
@Service
class OrderService(
    private val acceptance: OrderAcceptance,
    private val cancels: CancelWork,
    private val accounts: AccountStore,
    private val orders: OrderStore,
    private val transactions: TransactionTemplate,
) {
    fun place(userId: String?, request: BrokerOrderRequest): BrokerOrderResult {
        val user = userId ?: throw VirtualRequestRefused(400, "USER_REQUIRED")
        OrderRequestCheck.check(request, OrderRequestCheck.environment(request.environment))
        val hash = OrderRequestCheck.hash(request)
        replay(user, request.brokerRequestId, request.orderId, hash)?.let { return it }
        return try {
            transactions.execute { result(acceptance.accept(user, request, hash), replayed = false) }!!
        } catch (_: DataIntegrityViolationException) {
            replay(user, request.brokerRequestId, request.orderId, hash) ?: throw VirtualRequestRefused(409, "IDEMPOTENCY_CONFLICT")
        }
    }

    fun cancel(userId: String?, request: BrokerCancelRequest): BrokerOrderResult {
        val user = userId ?: throw VirtualRequestRefused(400, "USER_REQUIRED")
        OrderRequestCheck.environment(request.environment)
        return transactions.execute {
            val order = orders.find(request.targetBrokerOrderKey)?.takeIf { it.accountId == request.accountId }
            val account = order?.let { accounts.find(it.accountId) }?.takeIf { it.ownedBy(user) }
                ?: throw VirtualRequestRefused(404, "ORDER_NOT_FOUND")
            val done = cancels.cancelLocked(order.orderId, account, "USER_CANCEL")
            val now = orders.find(order.orderId)!!
            when {
                done -> cancelResult(request, now, BrokerOutcome.ACCEPTED, null, replayed = false)
                now.status == VirtualOrderStatus.CANCELED -> cancelResult(request, now, BrokerOutcome.ACCEPTED, null, replayed = true)
                else -> cancelResult(request, now, BrokerOutcome.REJECTED, "ORDER_NOT_OPEN", replayed = false)
            }
        }!!
    }

    /** `GET .../orders/by-request/{brokerRequestId}`: what was decided and where the order is now (05 0장 결과 불명). */
    fun state(userId: String?, brokerRequestId: String): BrokerOrderState {
        val order = orders.byRequest(brokerRequestId)?.takeIf { owned(userId, it) } ?: throw VirtualRequestRefused(404, "ORDER_NOT_FOUND")
        return BrokerOrderState(result(order, replayed = true), order.status.name, order.filledQuantity, order.averageFillPrice)
    }

    private fun replay(userId: String, brokerRequestId: String, orderId: String, hash: String): BrokerOrderResult? {
        val stored = orders.byRequest(brokerRequestId)
        if (stored == null) {
            // Same order, another attempt: only allowed when nothing was stored for the first one (06 4-1).
            if (orders.find(orderId) != null) throw VirtualRequestRefused(409, "PREVIOUS_ATTEMPT_NOT_FINAL")
            return null
        }
        if (!owned(userId, stored)) throw VirtualRequestRefused(404, "ACCOUNT_NOT_FOUND")
        if (stored.requestHash != hash) throw VirtualRequestRefused(409, "IDEMPOTENCY_CONFLICT")
        return result(stored, replayed = true)
    }

    private fun owned(userId: String?, order: VirtualOrder) = accounts.find(order.accountId)?.ownedBy(userId) == true

    private fun result(order: VirtualOrder, replayed: Boolean): BrokerOrderResult {
        val rejected = order.status == VirtualOrderStatus.REJECTED
        return BrokerOrderResult(order.brokerRequestId, if (rejected) BrokerOutcome.REJECTED else BrokerOutcome.ACCEPTED,
            if (rejected) "BROKER_REJECTED" else null, order.orderId, order.acceptedAt, order.rejectCode, replayed, Broker.VIRTUAL)
    }

    private fun cancelResult(request: BrokerCancelRequest, order: VirtualOrder, outcome: BrokerOutcome, code: String?, replayed: Boolean) =
        BrokerOrderResult(request.brokerRequestId, outcome, if (code != null) "BROKER_REJECTED" else null, order.orderId, order.updatedAt,
            code, replayed, Broker.VIRTUAL)
}
