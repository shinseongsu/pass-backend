package com.pass.broker.fake.application

import com.pass.broker.fake.domain.FakeAccount
import com.pass.broker.fake.domain.FakeHolding
import com.pass.core.InvestEnvironment

// Fictional starting balances. Symbols and names are made up so they are never mistaken for real holdings.
internal object FakeSeed {
    fun accounts(): Map<InvestEnvironment, FakeAccount> = mapOf(
        InvestEnvironment.KR_DEMO to FakeAccount(
            cash = "1000000".toBigDecimal(),
            holdings = listOf(
                holding("900001", "가짜전자", "KRX", "10", "70000", "72100", "1.25"),
                holding("900002", "가짜화학", "KRX", "3", "450000", "432000", "-0.80"),
            ),
        ),
        InvestEnvironment.US_DEMO to FakeAccount(
            cash = null,
            holdings = listOf(
                holding("FAKE", "Fake Systems", "NASD", "5", "120.50", "131.25"),
                holding("FKNY", "Fake Industrials", "NYSE", "2", "88.10", "85.40"),
            ),
        ),
    )

    private fun holding(symbol: String, name: String, exchange: String, quantity: String, average: String, current: String, change: String? = null) =
        FakeHolding(symbol, name, exchange, quantity.toBigDecimal(), quantity.toBigDecimal(), average.toBigDecimal(),
            current.toBigDecimal(), change?.toBigDecimal())
}
