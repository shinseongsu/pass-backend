package com.pass.broker.kis.domain

import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import com.pass.core.Market

/**
 * One (account, environment) pair this broker server can serve. Only the internal accountId leaves this server;
 * the real account number stays in memory next to the KIS keys (06-증권사-연결.md 4-5).
 */
data class AccountBinding(
    val accountId: String,
    val environment: InvestEnvironment,
    val market: Market,
    val currency: Currency,
    val credentialsReady: Boolean,
) {
    init {
        require(environment.brokerPaper) { "only paper environments are bound" }
    }
}
