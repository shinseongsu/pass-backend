package com.pass.account.infrastructure.broker

import com.pass.account.application.port.VirtualLedgerSource
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.copy.OrderLine
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.support.internalapi.InternalClients
import org.slf4j.MDC

/**
 * broker-virtual's read API for the copy (03 9.2). Outside a screen request (Kafka listener, reconcile job) there is no
 * signed user, so the user named by the event or the ledger row is put in MDC for the call: support-internal-api signs
 * it as `X-Pass-User-Id`, and broker-virtual still answers only that user's own account (09 6.3). account-server is in
 * broker-virtual's allow list for `/internal/v1/broker/accounts/{id}/...` (read only; orders stay trade-only).
 */
class BrokerVirtualLedger(private val direct: BrokerVirtualSource) : VirtualLedgerSource {
    /** Never opens accounts (보안 L-27): a forged `userId` in an event must not create an account with opening cash. */
    override fun accounts(userId: String): List<BrokerAccountView> = asUser(userId) { direct.existingAccounts() }

    override fun balance(userId: String, accountId: String): AccountSnapshot = asUser(userId) { direct.balance(accountId) }

    override fun orders(userId: String, accountId: String): List<OrderLine> = asUser(userId) {
        direct.orders(accountId).map {
            OrderLine(it.orderId, it.clientOrderId, it.symbol, it.exchange, it.side, it.orderType, it.quantity, it.limitPrice, it.status,
                it.rejectCode, it.filledQuantity, it.averageFillPrice, it.acceptedAt, it.updatedAt)
        }
    }

    override fun order(userId: String, accountId: String, orderId: String): OrderLine? = asUser(userId) {
        direct.order(accountId, orderId)?.let {
            OrderLine(it.orderId, it.clientOrderId, it.symbol, it.exchange, it.side, it.orderType, it.quantity, it.limitPrice, it.status,
                it.rejectCode, it.filledQuantity, it.averageFillPrice, it.acceptedAt, it.updatedAt)
        }
    }

    private fun <T> asUser(userId: String, block: () -> T): T {
        val previous = MDC.get(InternalClients.USER_ID_MDC_KEY)
        MDC.put(InternalClients.USER_ID_MDC_KEY, userId)
        try {
            return block()
        } finally {
            if (previous == null) MDC.remove(InternalClients.USER_ID_MDC_KEY) else MDC.put(InternalClients.USER_ID_MDC_KEY, previous)
        }
    }
}
