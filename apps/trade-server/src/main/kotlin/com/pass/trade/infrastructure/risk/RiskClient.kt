package com.pass.trade.infrastructure.risk

import com.pass.contracts.internal.risk.RiskCheckRequest
import com.pass.contracts.internal.risk.RiskCheckResult
import com.pass.contracts.internal.risk.RiskDecision
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import com.pass.support.internalapi.post
import com.pass.trade.application.port.RiskAnswer
import com.pass.trade.application.port.RiskGateway
import com.pass.trade.domain.TradeOrder

/**
 * risk-server check (05 6-2 4번): connect 300 ms, whole call 800 ms (application.yaml target). One more try only when the
 * connection itself failed; any other failure is "risk unavailable" and the order is not sent.
 */
class RiskClient(private val risk: InternalClient) : RiskGateway {
    override fun check(order: TradeOrder): RiskAnswer {
        val request = RiskCheckRequest(order.id, order.clientOrderId, order.kind, order.userId, order.accountId, order.environment,
            order.market, order.exchange, order.symbol, order.side, order.orderType, order.quantity, order.price, order.currency, order.source,
            order.orderAmount)
        return try {
            answer(call(request))
        } catch (failure: InternalCallFailure) {
            if (failure.kind != InternalFailureKind.NOT_SENT) return RiskAnswer.Unavailable
            try { answer(call(request)) } catch (_: RuntimeException) { RiskAnswer.Unavailable }
        } catch (_: RuntimeException) {
            RiskAnswer.Unavailable
        }
    }

    private fun call(request: RiskCheckRequest): RiskCheckResult = risk.post("/internal/v1/risk/checks", request)

    private fun answer(result: RiskCheckResult): RiskAnswer =
        if (result.decision == RiskDecision.APPROVED) RiskAnswer.Approved else RiskAnswer.Rejected(result.rejectCode ?: "REJECTED", result.message)
}
