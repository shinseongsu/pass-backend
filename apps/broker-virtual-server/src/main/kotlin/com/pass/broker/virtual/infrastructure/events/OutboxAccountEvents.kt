package com.pass.broker.virtual.infrastructure.events

import com.pass.broker.virtual.application.port.AccountEvents
import com.pass.broker.virtual.domain.CorporateActionEntry
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.contracts.event.AccountCorporateActionPayload
import com.pass.contracts.event.AccountEventTypes
import com.pass.contracts.event.AccountResetPayload
import com.pass.contracts.event.AccountTopics
import com.pass.core.InvestEnvironment
import com.pass.support.kafka.OutboxWriter
import java.math.BigDecimal
import java.time.Instant
import org.springframework.stereotype.Component

/** `broker.account.reset` (결정 B4) through the outbox: key and aggregate = the account that ended, version = the new round. */
@Component
class OutboxAccountEvents(private val outbox: OutboxWriter) : AccountEvents {
    override fun reset(previous: VirtualAccount, next: VirtualAccount, openingCash: BigDecimal, canceledOrders: Int) {
        val environment = InvestEnvironment.virtualFor(next.market).id
        val payload = AccountResetPayload(next.userId, next.market.name, environment, next.currency.name, previous.accountId,
            next.accountId, next.generation, openingCash, canceledOrders, next.openedAt)
        outbox.append(AccountTopics.ACCOUNT, "virtual-account",
            outbox.envelope(AccountEventTypes.RESET, previous.accountId, next.generation.toLong(), payload, next.openedAt, environment))
    }

    /** 09 4.2-2: key = the account; version = the entry's step (receivers filter by `eventId` only, the type is not versioned). */
    override fun corporateAction(account: VirtualAccount, entry: CorporateActionEntry, kind: String, at: Instant) {
        val environment = InvestEnvironment.virtualFor(account.market).id
        val payload = AccountCorporateActionPayload(account.userId, account.accountId, account.market.name, environment, entry.currency,
            entry.key.actionId, entry.actionType, kind, entry.symbol, entry.exchange, entry.quantityBefore, entry.quantityAfter,
            entry.cashPerShare, entry.grossAmount, entry.taxAmount, entry.netAmount, entry.fractionCash, entry.averagePriceAfter,
            entry.payDate, at)
        val step = if (kind == "DIVIDEND_PAID") 2L else 1L
        outbox.append(AccountTopics.ACCOUNT, "virtual-account",
            outbox.envelope(AccountEventTypes.CORPORATE_ACTION, account.accountId, step, payload, at, environment))
    }
}
