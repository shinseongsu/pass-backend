package com.pass.account.domain

import com.pass.core.InvestEnvironment
import java.time.Instant

data class AccountSnapshot(
    val environment: InvestEnvironment,
    val updatedAt: Instant,
    val summary: AccountSummary,
    val holdings: List<Holding>,
)
