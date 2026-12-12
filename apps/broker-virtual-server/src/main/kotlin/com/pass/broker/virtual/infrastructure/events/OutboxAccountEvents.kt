package com.pass.broker.virtual.infrastructure.events

import com.pass.broker.virtual.application.port.AccountEvents
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.contracts.event.AccountEventTypes
import com.pass.contracts.event.AccountResetPayload
import com.pass.contracts.event.AccountTopics
import com.pass.core.InvestEnvironment
import com.pass.support.kafka.OutboxWriter
import java.math.BigDecimal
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
}
