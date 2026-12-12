package com.pass.account.application

import com.pass.account.domain.AccountSnapshot
import com.pass.core.InvestEnvironment

/** Where balances come from. Today: broker-kis-server's internal API. From stage 8: the account copy in Vitess. */
interface AccountBalanceSource {
    fun read(environment: InvestEnvironment, requestId: String): AccountSnapshot
}
