package com.pass.account.infrastructure.broker

import com.pass.account.application.AccountBalanceSource
import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.AccountSummary
import com.pass.account.domain.Holding
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerAccountsResponse
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.InvestEnvironment
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalClients
import com.pass.support.internalapi.InternalFailureKind
import com.pass.support.internalapi.get
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.stereotype.Component

/** Reads balances through broker-kis-server (06-증권사-연결.md 6-4, 6-5). Keeps the user-facing errors of before. */
@Component
class BrokerAccountBalanceSource(private val broker: InternalClient) : AccountBalanceSource {
    @Autowired
    constructor(clients: InternalClients) : this(clients.forTarget("broker-kis-server"))

    override fun read(environment: InvestEnvironment, requestId: String): AccountSnapshot = try {
        val accounts = broker.get<BrokerAccountsResponse>("/internal/v1/broker/accounts")
        val account = accounts.accounts.find { it.environment == environment.id }
            ?: throw AccountFailure(AccountError.CONFIGURATION_REQUIRED)
        val balance = broker.get<BalanceSnapshot>("/internal/v1/broker/accounts/${account.accountId}/balance",
            mapOf("environment" to environment.id))
        toSnapshot(environment, balance)
    } catch (failure: InternalCallFailure) {
        throw translate(failure)
    }

    private fun toSnapshot(environment: InvestEnvironment, balance: BalanceSnapshot): AccountSnapshot {
        if (balance.environment != environment.id) throw AccountFailure(AccountError.INVALID_RESPONSE)
        val summary = balance.summary
        return AccountSnapshot(
            environment = environment,
            updatedAt = balance.asOf,
            summary = AccountSummary(summary.valuation, summary.purchaseAmount, summary.profit, summary.cash, summary.totalAssets),
            holdings = balance.holdings.map {
                Holding(it.symbol, it.name, it.exchange, environment.currency, it.quantity, it.availableQuantity, it.averagePrice,
                    it.currentPrice, it.purchaseAmount, it.valuation, it.profit, it.profitRate, it.priceChangeRate)
            },
        )
    }

    private fun translate(failure: InternalCallFailure): AccountFailure {
        val problem = failure.problem
        val code = BrokerErrorCode.fromCode(problem?.code)
        if (code != null) {
            val error = if (code == BrokerErrorCode.ACCOUNT_NOT_FOUND) AccountError.CONFIGURATION_REQUIRED else AccountError.valueOf(code.name)
            return AccountFailure(error, problem?.detail ?: error.message, problem?.brokerCode)
        }
        return when (failure.kind) {
            InternalFailureKind.NOT_SENT, InternalFailureKind.UNKNOWN ->
                AccountFailure(AccountError.UPSTREAM_UNREACHABLE, "증권사 연결 서버에 연결하지 못했습니다. 잠시 후 다시 조회해 주세요.")
            InternalFailureKind.RATE_LIMITED -> AccountFailure(AccountError.RATE_LIMITED)
            else -> AccountFailure(AccountError.INTERNAL_ERROR)
        }
    }
}
