package com.pass.account.infrastructure.broker

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.VirtualAccountSource
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.AccountSummary
import com.pass.account.domain.Holding
import com.pass.contracts.internal.broker.AccountResetResult
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.contracts.internal.broker.BrokerAccountsResponse
import com.pass.contracts.internal.broker.VirtualAccountTerms
import com.pass.contracts.internal.broker.VirtualOrderView
import com.pass.contracts.internal.broker.VirtualOrdersResponse
import com.pass.core.InvestEnvironment
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import com.pass.support.internalapi.get
import com.pass.support.internalapi.post

/** broker-virtual-server's internal API (09 6.2). The signed user header travels with every call (support-internal-api). */
class BrokerVirtualSource(private val broker: InternalClient) : VirtualAccountSource {
    override fun accounts(): List<BrokerAccountView> = call { broker.get<BrokerAccountsResponse>("/internal/v1/broker/accounts").accounts }

    /** The user's accounts without opening missing ones (보안 L-27): for the copy, whose user comes from events and rows. */
    fun existingAccounts(): List<BrokerAccountView> = call { broker.get<BrokerAccountsResponse>("/internal/v1/broker/accounts/existing").accounts }

    override fun terms(): VirtualAccountTerms = call { broker.get<VirtualAccountTerms>("/internal/v1/broker/accounts/terms") }

    override fun balance(accountId: String): AccountSnapshot = call {
        val balance = broker.get<BalanceSnapshot>("/internal/v1/broker/accounts/${segment(accountId)}/balance")
        val environment = InvestEnvironment.fromId(balance.environment)?.takeIf { it.virtual } ?: throw AccountFailure(AccountError.INVALID_RESPONSE)
        val s = balance.summary
        AccountSnapshot(environment, balance.asOf, AccountSummary(s.valuation, s.purchaseAmount, s.profit, s.cash, s.totalAssets),
            balance.holdings.map {
                Holding(it.symbol, it.name, it.exchange, environment.currency, it.quantity, it.availableQuantity, it.averagePrice,
                    it.currentPrice, it.purchaseAmount, it.valuation, it.profit, it.profitRate, it.priceChangeRate, it.priceStatus)
            })
    }

    override fun orders(accountId: String): List<VirtualOrderView> = call {
        broker.get<VirtualOrdersResponse>("/internal/v1/broker/accounts/${segment(accountId)}/orders").orders
    }

    override fun corporateActions(accountId: String) = call {
        broker.get<com.pass.contracts.internal.broker.AccountCorporateActionsResponse>(
            "/internal/v1/broker/accounts/${segment(accountId)}/corporate-actions").entries
    }

    /** 결정 C3: one order of the account, or null when broker-virtual says `ORDER_NOT_FOUND` (the account itself is the user's). */
    fun order(accountId: String, orderId: String): VirtualOrderView? {
        val path = "/internal/v1/broker/accounts/${segment(accountId)}/orders"
        // broker-virtual order IDs are UUIDs (09 6.2): a line with any other ID cannot be there.
        if (!orderId.matches(UUID)) return null
        return try {
            broker.get<VirtualOrderView>("$path/$orderId")
        } catch (failure: InternalCallFailure) {
            if (failure.status == 404 && failure.problem?.code == "ORDER_NOT_FOUND") null else call { throw failure }
        }
    }

    /** 결정 B4 (09 4.2-1). broker-virtual's 409 codes become the screen's refusals; anything else is a failure. */
    override fun reset(accountId: String): AccountResetResult = call {
        try {
            broker.post<AccountResetResult>("/internal/v1/broker/accounts/${segment(accountId)}/reset", emptyMap<String, String>())
        } catch (failure: InternalCallFailure) {
            val refusal = AccountError.entries.firstOrNull { it.resetRefusal && it.name == failure.problem?.code }
            if (failure.status == 409 && refusal != null) throw AccountFailure(refusal)
            throw failure
        }
    }

    // Account IDs are UUIDs; anything else never reaches the other server's path.
    private fun segment(accountId: String): String =
        accountId.takeIf { it.matches(UUID) } ?: throw AccountFailure(AccountError.ACCOUNT_NOT_FOUND)

    private companion object {
        val UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }

    private fun <T> call(block: () -> T): T = try {
        block()
    } catch (failure: InternalCallFailure) {
        throw when {
            failure.status == 404 -> AccountFailure(AccountError.ACCOUNT_NOT_FOUND)
            failure.kind == InternalFailureKind.NOT_SENT || failure.kind == InternalFailureKind.UNKNOWN ->
                AccountFailure(AccountError.UPSTREAM_UNREACHABLE, "가상계좌 서버에 연결하지 못했습니다. 잠시 후 다시 조회해 주세요.")
            else -> AccountFailure(AccountError.INTERNAL_ERROR)
        }
    }
}
