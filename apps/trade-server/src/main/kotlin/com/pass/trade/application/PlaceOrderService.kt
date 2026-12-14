package com.pass.trade.application

import com.pass.core.OrderStatus
import com.pass.core.UuidV7
import com.pass.trade.application.port.AccountDirectory
import com.pass.trade.application.port.BrokerAnswer
import com.pass.trade.application.port.BrokerGateway
import com.pass.trade.application.port.InstrumentTypes
import com.pass.trade.application.port.OrderEvents
import com.pass.trade.application.port.OrderStore
import com.pass.trade.application.port.RiskAnswer
import com.pass.trade.application.port.RiskGateway
import com.pass.trade.domain.Cause
import com.pass.trade.domain.OrderDraft
import com.pass.trade.domain.RejectKind
import com.pass.trade.domain.TradeOrder
import com.pass.support.logging.TraceIds
import java.time.Clock
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

/**
 * New orders, the synchronous path of 05 6-2: checks → CREATED (one transaction) → kill switch copy → risk → SENDING
 * (committed before anything is sent) → broker-virtual → result. The order row exists before risk or the broker hear of
 * it, so two clicks with one `clientOrderId` make one order. UNKNOWN is never sent again; it is confirmed by asking.
 */
@Service
class PlaceOrderService(
    private val orders: OrderStore,
    private val events: OrderEvents,
    private val writer: OrderWriter,
    private val accounts: AccountDirectory,
    private val risk: RiskGateway,
    private val broker: BrokerGateway,
    private val instruments: InstrumentTypes,
    private val killSwitch: KillSwitchMirror,
    private val readiness: TradeReadiness,
    private val settings: TradeSettings,
    private val transactions: TransactionTemplate,
    private val log: TradeLog,
    private val clock: Clock,
) {
    /** A screen order: the source is always `manual` (05 6-1). */
    fun place(userId: String?, request: NewOrderRequest): OrderView = place(userId, request, "manual")

    /**
     * Same path for every source. [source] is `manual` or, from the internal entry, `strategy:<strategy ID>` (07 A6): the
     * signed user is the strategy's owner, so the account, environment and limits are checked exactly as for the screen.
     */
    fun place(userId: String?, request: NewOrderRequest, source: String): OrderView {
        val user = userId ?: throw TradeFailure(401, "LOGIN_REQUIRED", "로그인이 필요합니다.")
        readiness.require()
        val environment = try {
            OrderRules.environment(request.environment)
        } catch (failure: TradeFailure) {
            log.error("order.live.blocked", "environment" to request.environment?.take(16), "where" to "trade")
            throw failure
        }
        val draft = OrderRules.draft(user, request, environment, source)
        replay(draft)?.let { return it }
        val account = accounts.accountsOf(user).firstOrNull { it.accountId == draft.accountId }
            ?: throw TradeFailure(404, "ACCOUNT_NOT_FOUND", "계좌를 찾을 수 없습니다.")
        if (account.environment != draft.environment) throw TradeFailure(403, "LIVE_ORDER_FORBIDDEN", "계좌의 투자 환경과 주문 환경이 다릅니다.")
        log.info("order.request.received", "clientOrderId" to draft.clientOrderId, "accountId" to draft.accountId,
            "market" to draft.market.name, "orderType" to draft.orderType.name, "source" to draft.source)
        val type = instruments.typeOf(draft.exchange, draft.symbol)
        if (type == null) log.warn("order.instrument.type.unknown", "clientOrderId" to draft.clientOrderId, "symbol" to draft.symbol)
        val order = try {
            transactions.execute { create(draft, type) }!!
        } catch (_: DataIntegrityViolationException) {
            return replay(draft) ?: throw TradeFailure(409, "IDEMPOTENCY_CONFLICT", "같은 주문 번호로 다른 주문이 있습니다.")
        }
        return send(order.id)
    }

    private fun create(draft: OrderDraft, instrumentType: String?): TradeOrder {
        val order = TradeOrder.create(UuidV7.next().toString(), draft, TraceIds.current(), instrumentType)
        orders.insert(order)
        events.record(order, null, Cause.API)
        return order
    }

    private fun send(orderId: String): OrderView {
        val created = orders.find(orderId)!!
        if (killSwitch.blocks(created.source)) return reject(orderId, RejectKind.KILL_SWITCH, null, null)
        val started = System.nanoTime()
        val answer = risk.check(created)
        log.info("order.risk.call", "orderId" to orderId, "result" to answer.javaClass.simpleName, "durationMs" to (System.nanoTime() - started) / 1_000_000)
        when (answer) {
            is RiskAnswer.Rejected -> return reject(orderId, RejectKind.RISK_REJECTED, answer.code, answer.message)
            RiskAnswer.Unavailable -> return reject(orderId, RejectKind.RISK_UNAVAILABLE, null, null)
            RiskAnswer.Approved -> Unit
        }
        // CREATED → SENDING must be committed before the broker hears anything; if it fails, nothing is sent (05 9-0).
        val sending = writer.locked(orderId) { order ->
            order.status == OrderStatus.CREATED && writer.step(order, Cause.API) { startSending(clock.instant()) }
        }
        if (!sending) return OrderView.of(orders.find(orderId)!!)
        var result = call(orderId, 1)
        if (result == BrokerAnswer.NotSent) {
            Thread.sleep(settings.notSentRetryDelay.toMillis())
            writer.locked(orderId) { if (it.status == OrderStatus.SENDING) it.retrySending() }
            result = call(orderId, 2)
        }
        writer.locked(orderId) { order -> BrokerResults.apply(writer, order, result, Cause.BROKER_RESPONSE) }
        return OrderView.of(orders.find(orderId)!!)
    }

    private fun call(orderId: String, attempt: Int): BrokerAnswer {
        val order = orders.find(orderId)!!
        val started = System.nanoTime()
        log.info("order.broker.call.start", "orderId" to orderId, "attempt" to attempt)
        val answer = broker.place(order, attempt)
        log.info("order.broker.call.end", "orderId" to orderId, "attempt" to attempt, "resultClass" to answer.javaClass.simpleName,
            "durationMs" to (System.nanoTime() - started) / 1_000_000)
        return answer
    }

    private fun reject(orderId: String, kind: String, code: String?, message: String?): OrderView {
        val order = writer.locked(orderId) { order -> writer.step(order, Cause.API) { reject(kind, code) }; order }
        return OrderView.of(order, riskMessage = message)
    }

    /** Same `clientOrderId` again: the stored order as it is now (200 + replayed), or 409 when the content differs. */
    private fun replay(draft: OrderDraft): OrderView? {
        val stored = orders.byClientOrderId(draft.userId, draft.clientOrderId) ?: return null
        if (stored.requestHash != draft.requestHash) throw TradeFailure(409, "IDEMPOTENCY_CONFLICT", "같은 주문 번호로 다른 주문이 있습니다.")
        log.info("order.request.replayed", "orderId" to stored.id, "clientOrderId" to stored.clientOrderId)
        return OrderView.of(stored, replayed = true)
    }
}

/** How a broker-virtual answer moves an order (05 6-3 표). Later facts win: a fill that came first is never undone. */
object BrokerResults {
    fun apply(writer: OrderWriter, order: TradeOrder, answer: BrokerAnswer, cause: Cause) {
        val status = order.status
        if (status != OrderStatus.SENDING && status != OrderStatus.UNKNOWN) return
        when (answer) {
            is BrokerAnswer.Accepted -> writer.step(order, cause) { accept(answer.brokerOrderNo) }
            is BrokerAnswer.Rejected -> writer.step(order, cause) { reject(RejectKind.BROKER_REJECTED, answer.code) }
            BrokerAnswer.NotSent -> if (status == OrderStatus.SENDING) writer.step(order, cause) { reject(RejectKind.NOT_SENT, null) }
            BrokerAnswer.RateLimited -> if (status == OrderStatus.SENDING) writer.step(order, cause) { reject(RejectKind.RATE_LIMITED, null) }
            BrokerAnswer.Unknown, BrokerAnswer.Absent -> if (status == OrderStatus.SENDING) writer.step(order, cause) { move(OrderStatus.UNKNOWN) }
        }
    }
}
