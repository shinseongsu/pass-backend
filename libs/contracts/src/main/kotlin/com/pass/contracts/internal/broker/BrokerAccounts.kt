package com.pass.contracts.internal.broker

import com.fasterxml.jackson.annotation.JsonInclude
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.core.Market

// GET /internal/v1/broker/accounts (06-증권사-연결.md 6-4). No account numbers, only internal accountIds.
data class BrokerAccountsResponse(
    val broker: Broker,
    val accounts: List<BrokerAccountView>,
)

data class BrokerAccountView(
    val accountId: String,
    val broker: Broker,
    /** InvestEnvironment id such as `kr-demo`. Live environments are never listed. */
    val environment: String,
    val market: Market,
    val currency: Currency,
    val orderEnabled: Boolean,
    /** 회차 (결정 B4): 1 for the first account of (user, market), +1 per reset. broker-virtual only; null elsewhere. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val generation: Int? = null,
    /** When this account (this round) opened. broker-virtual only. */
    @get:JsonInclude(JsonInclude.Include.NON_NULL) val openedAt: java.time.Instant? = null,
)

/**
 * `POST /internal/v1/broker/accounts/{accountId}/reset` (결정 B4, 09 4.2-1): the old account is CLOSED (`RESET`) and this new
 * one is OPEN with the opening cash. [canceledOrders] = open orders of the old account canceled first (`ACCOUNT_RESET`).
 */
data class AccountResetResult(
    val accountId: String,
    val previousAccountId: String,
    val market: Market,
    val environment: String,
    val generation: Int,
    val openedAt: java.time.Instant,
    val canceledOrders: Int,
)
