package com.pass.account

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.account.application.port.VirtualLedgerSource
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.AccountSummary
import com.pass.account.domain.Holding
import com.pass.account.domain.copy.OrderLine
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import java.math.BigDecimal
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary

/** broker-virtual in memory: one domestic account per user, 1,000만 원 start, one holding. Answers only the owner (09 6.3). */
class FakeLedger : VirtualLedgerSource {
    private data class Entry(val userId: String, val symbol: String, val quantity: BigDecimal, val price: BigDecimal)
    private val accounts = ConcurrentHashMap<String, Entry>()
    private val orders = ConcurrentHashMap<String, List<OrderLine>>()

    /** broker-virtual's order list for [accountId], newest first (보안 L-28 order reconcile). */
    fun orders(accountId: String, lines: List<OrderLine>) {
        orders[accountId] = lines
    }

    fun put(accountId: String, userId: String, holding: Pair<String, String>, symbol: String = "005930") {
        accounts[accountId] = Entry(userId, symbol, BigDecimal(holding.first), BigDecimal(holding.second))
    }

    override fun accounts(userId: String): List<BrokerAccountView> = accounts.filterValues { it.userId == userId }.keys.map {
        BrokerAccountView(it, Broker.VIRTUAL, "kr-virtual", Market.DOMESTIC, Currency.KRW, true)
    }

    override fun balance(userId: String, accountId: String): AccountSnapshot {
        val entry = accounts[accountId]?.takeIf { it.userId == userId } ?: throw AccountFailure(AccountError.ACCOUNT_NOT_FOUND)
        val amount = entry.quantity * entry.price
        val holding = Holding(entry.symbol, entry.symbol, "KRX", "KRW", entry.quantity, entry.quantity, entry.price, entry.price,
            amount, amount, BigDecimal.ZERO, BigDecimal.ZERO, null, "OWNER_ONLY")
        return AccountSnapshot(InvestEnvironment.KR_VIRTUAL, Instant.now(),
            AccountSummary(amount, amount, BigDecimal.ZERO, START - amount, START), listOf(holding))
    }

    override fun orders(userId: String, accountId: String): List<OrderLine> {
        accounts[accountId]?.takeIf { it.userId == userId } ?: throw AccountFailure(AccountError.ACCOUNT_NOT_FOUND)
        return orders[accountId].orEmpty()
    }

    /** 결정 C3: one order of the owner's account; null = ORDER_NOT_FOUND. Every question is counted. */
    override fun order(userId: String, accountId: String, orderId: String): OrderLine? {
        asked.add(orderId)
        accounts[accountId]?.takeIf { it.userId == userId } ?: throw AccountFailure(AccountError.ACCOUNT_NOT_FOUND)
        return orders[accountId].orEmpty().firstOrNull { it.orderId == orderId }
    }

    val asked: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf())

    @TestConfiguration
    class Config {
        @Bean @Primary
        fun fakeLedger() = FakeLedger()

        /** instrument for the end-of-day run: every weekday trades, 1 USD = 1,400 KRW. */
        @Bean @Primary
        fun tradingDays() = com.pass.account.application.port.TradingDays { true }

        @Bean @Primary
        fun fxRates() = com.pass.account.application.port.FxRates { BigDecimal(1400) }
    }

    private companion object {
        val START = BigDecimal(10_000_000)
    }
}
