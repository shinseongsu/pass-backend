package com.pass.broker.kis.application

import com.pass.broker.kis.domain.AccountBinding
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.core.Broker
import com.pass.core.InvestEnvironment

/** What a broker connection can do. Same shape in every broker server (06-증권사-연결.md 3장 "공통 포트"). */
interface BrokerGateway {
    val broker: Broker

    fun balance(binding: AccountBinding): BalanceSnapshot

    /** Current price on the paper connection. [exchange] is required for overseas (NAS, NYS, AMS). */
    fun quote(environment: InvestEnvironment, exchange: String?, symbol: String): BrokerQuote

    /** Daily bars between two days, oldest first (06 6-6 봉, 18단계). [exchange] is required for overseas. */
    fun dailyBars(environment: InvestEnvironment, exchange: String?, symbol: String, from: java.time.LocalDate, to: java.time.LocalDate):
        List<com.pass.contracts.internal.broker.PriceBar> = throw BrokerFailure(BrokerErrorCode.INTERVAL_NOT_SUPPORTED)
}

interface AccountBindings {
    fun all(): List<AccountBinding>

    fun find(accountId: String, environmentId: String): AccountBinding? =
        all().find { it.accountId == accountId && it.environment.id == environmentId }
}

/** A failure the internal API reports as `InternalProblem.code`. `detail` is a fixed user-safe sentence. */
class BrokerFailure(
    val code: BrokerErrorCode,
    val detail: String? = null,
    val brokerCode: String? = null,
) : RuntimeException(code.name)
