package com.pass.broker.kis.application

import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.InvestEnvironment
import org.springframework.stereotype.Service

@Service
class BalanceQueryService(
    private val gateway: BrokerGateway,
    private val bindings: AccountBindings,
    private val log: BrokerLog,
) {
    fun balance(accountId: String, environmentId: String?): BalanceSnapshot {
        val environment = InvestEnvironment.fromId(environmentId)
        try {
            // Virtual accounts belong to broker-virtual-server, never to KIS (09 15장).
            if (environment == null || environment.virtual) throw BrokerFailure(BrokerErrorCode.INVALID_ENVIRONMENT)
            log.event(environment, accountId, "broker.balance.start", "started")
            // Live keys are not used by this project (06-증권사-연결.md 6-12, off). Refuse before any lookup.
            if (environment.live) throw BrokerFailure(BrokerErrorCode.CONFIGURATION_REQUIRED)
            val binding = bindings.find(accountId, environment.id) ?: throw BrokerFailure(BrokerErrorCode.ACCOUNT_NOT_FOUND)
            val snapshot = gateway.balance(binding)
            if (snapshot.environment != environment.id) throw BrokerFailure(BrokerErrorCode.INVALID_RESPONSE)
            log.event(environment, accountId, "broker.balance.complete", "success")
            return snapshot
        } catch (exception: Exception) {
            val failure = exception as? BrokerFailure ?: BrokerFailure(BrokerErrorCode.INTERNAL_ERROR)
            log.event(environment, accountId, "broker.balance.failed", "failed", failure.code.name, failure.brokerCode)
            throw failure
        }
    }
}
