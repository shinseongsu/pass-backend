package com.pass.account.application

import com.pass.account.domain.AccountSnapshot
import com.pass.core.InvestEnvironment
import org.springframework.stereotype.Service

@Service
class QueryAccountService(private val balances: AccountBalanceSource, private val audit: AccountLog) {
    fun query(environmentId: String?, requestId: String): AccountSnapshot {
        val environment = InvestEnvironment.fromId(environmentId)
        try {
            // Virtual accounts (kr-virtual, us-virtual) are not read here: this path is the KIS paper balance (03 0장).
            if (environment == null || environment.virtual) throw AccountFailure(AccountError.INVALID_ENVIRONMENT)
            audit.event(requestId, environment, "account.start", "started")
            // Only paper credentials are configured. Reject live before invoking an external adapter.
            if (environment.live) throw AccountFailure(AccountError.CONFIGURATION_REQUIRED)
            val snapshot = balances.read(environment, requestId)
            if (snapshot.environment != environment) throw AccountFailure(AccountError.INVALID_RESPONSE)
            audit.event(requestId, environment, "account.complete", "success")
            return snapshot
        } catch (exception: Exception) {
            val failure = exception as? AccountFailure ?: AccountFailure(AccountError.INTERNAL_ERROR)
            audit.event(requestId, environment, "account.failed", "failed", code = failure.code, brokerCode = failure.brokerCode)
            throw failure
        }
    }
}
