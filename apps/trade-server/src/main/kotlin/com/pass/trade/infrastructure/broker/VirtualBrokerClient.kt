package com.pass.trade.infrastructure.broker

import com.pass.contracts.internal.broker.BrokerAccountsResponse
import com.pass.contracts.internal.broker.BrokerCancelRequest
import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.contracts.internal.broker.BrokerOrderResult
import com.pass.contracts.internal.broker.BrokerOrderState
import com.pass.contracts.internal.broker.BrokerOutcome
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import com.pass.support.internalapi.get
import com.pass.support.internalapi.post
import com.pass.trade.application.port.AccountDirectory
import com.pass.trade.application.port.BrokerAnswer
import com.pass.trade.application.port.BrokerGateway
import com.pass.trade.application.port.OwnedAccount
import com.pass.trade.domain.TradeOrder

/**
 * broker-virtual-server (09 6.2, 06 6-1 분류). `brokerRequestId = <orderId>:<attempt>` is its idempotency key. Failures:
 * no connection = NOT_SENT (safe to try the next attempt), 429 = RATE_LIMITED, 4xx = refused (nothing stored) except 409
 * (something is stored under that key: UNKNOWN), time-out, cut connection or 5xx = UNKNOWN (never sent again).
 */
class VirtualBrokerClient(private val broker: InternalClient) : BrokerGateway, AccountDirectory {
    override fun place(order: TradeOrder, attempt: Int): BrokerAnswer = classify {
        broker.post<BrokerOrderResult>("/internal/v1/broker/orders", BrokerOrderRequest("${order.id}:$attempt", order.clientOrderId,
            order.id, order.accountId, order.environment, order.market, order.exchange, order.symbol, order.side, order.orderType,
            order.quantity, order.price, order.currency, order.orderAmount, order.instrumentType)).let(::outcome)
    }

    override fun cancel(order: TradeOrder): BrokerAnswer = classify {
        broker.post<BrokerOrderResult>("/internal/v1/broker/orders/cancel",
            BrokerCancelRequest("${order.id}:c", order.id, order.accountId, order.environment, order.id)).let(::outcome)
    }

    override fun stored(order: TradeOrder, attempt: Int): BrokerAnswer = try {
        outcome(broker.get<BrokerOrderState>("/internal/v1/broker/orders/by-request/${order.id}:$attempt").result)
    } catch (failure: InternalCallFailure) {
        if (failure.status == 404) BrokerAnswer.Absent else BrokerAnswer.Unknown
    }

    override fun accountsOf(userId: String): List<OwnedAccount> =
        broker.get<BrokerAccountsResponse>("/internal/v1/broker/accounts").accounts.map { OwnedAccount(it.accountId, it.environment) }

    private fun outcome(result: BrokerOrderResult): BrokerAnswer = when (result.outcome) {
        BrokerOutcome.ACCEPTED -> BrokerAnswer.Accepted(result.brokerOrderKey)
        BrokerOutcome.REJECTED -> BrokerAnswer.Rejected(result.brokerCode ?: result.failureClass)
        BrokerOutcome.NOT_SENT -> BrokerAnswer.NotSent
        BrokerOutcome.UNKNOWN -> BrokerAnswer.Unknown
    }

    private fun classify(call: () -> BrokerAnswer): BrokerAnswer = try {
        call()
    } catch (failure: InternalCallFailure) {
        when {
            failure.kind == InternalFailureKind.NOT_SENT -> BrokerAnswer.NotSent
            failure.kind == InternalFailureKind.RATE_LIMITED -> BrokerAnswer.RateLimited
            failure.kind == InternalFailureKind.REJECTED && failure.status != 409 -> BrokerAnswer.Rejected(failure.problem?.code)
            else -> BrokerAnswer.Unknown
        }
    } catch (_: RuntimeException) {
        BrokerAnswer.Unknown
    }
}
