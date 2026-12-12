package com.pass.broker.kis.application

import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.contracts.internal.broker.BrokerAccountsResponse
import org.springframework.stereotype.Service

@Service
class AccountListService(private val gateway: BrokerGateway, private val bindings: AccountBindings) {
    fun list(): BrokerAccountsResponse = BrokerAccountsResponse(gateway.broker, bindings.all().map {
        // Orders open with trade-server and risk-server in stage 7; until then no account takes orders.
        BrokerAccountView(it.accountId, gateway.broker, it.environment.id, it.market, it.currency, orderEnabled = false)
    })

    /** UP when the environment's paper keys are configured. Does not call KIS. */
    fun health(): Map<String, Any> = mapOf(
        "broker" to gateway.broker,
        "environments" to bindings.all().map { mapOf("environment" to it.environment.id, "status" to if (it.credentialsReady) "UP" else "DOWN") },
    )
}
