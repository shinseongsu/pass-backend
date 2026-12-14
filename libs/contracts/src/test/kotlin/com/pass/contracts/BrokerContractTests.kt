package com.pass.contracts

import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.account.AccountRiskSnapshot
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BrokerAccountsResponse
import com.pass.contracts.internal.broker.BrokerOrderBook
import com.pass.contracts.internal.broker.BrokerOrderRequest
import com.pass.contracts.internal.broker.BrokerPriceLevel
import com.pass.contracts.internal.broker.BrokerOrderResult
import com.pass.contracts.internal.broker.BrokerQuote
import com.pass.contracts.internal.broker.BrokerSubscriptionRequest
import com.pass.contracts.internal.broker.BrokerSubscriptionsResponse
import com.pass.contracts.internal.broker.VirtualAccountTerms
import com.pass.contracts.internal.broker.VirtualOrdersResponse
import com.pass.contracts.internal.instrument.InstrumentOrderRules
import com.pass.contracts.internal.risk.RiskCheckRequest
import com.pass.contracts.internal.risk.RiskCheckResult
import kotlin.test.Test
import kotlin.test.assertEquals
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.kotlinModule
import tools.jackson.module.kotlin.readValue

class BrokerContractTests {
    private val mapper = JsonMapper.builder().addModule(kotlinModule()).build()

    private inline fun <reified T> roundTrip(name: String, server: String = "broker-kis-server") {
        val example = ContractExamples.internal(server, name)
        val parsed = mapper.readValue<T>(example)
        assertEquals(mapper.readTree(example), mapper.readTree(mapper.writeValueAsString(parsed)), "$name changed on round trip")
    }

    @Test
    fun `examples survive a round trip unchanged`() {
        roundTrip<BrokerAccountsResponse>("accounts")
        roundTrip<BalanceSnapshot>("balance")
        roundTrip<InternalProblem>("balance-problem")
        roundTrip<BrokerQuote>("quote")
        roundTrip<BrokerSubscriptionRequest>("subscriptions-request")
        roundTrip<BrokerSubscriptionsResponse>("subscriptions")
        roundTrip<BrokerOrderRequest>("order-request", "broker-virtual-server")
        roundTrip<BrokerOrderResult>("order-result", "broker-virtual-server")
        roundTrip<RiskCheckRequest>("check-request", "risk-server")
        roundTrip<RiskCheckResult>("check-result", "risk-server")
        roundTrip<InstrumentOrderRules>("order-rules", "instrument-server")
        roundTrip<AccountRiskSnapshot>("risk-snapshot", "account-server")
        roundTrip<VirtualOrdersResponse>("orders", "broker-virtual-server")
        roundTrip<VirtualAccountTerms>("terms", "broker-virtual-server")
        roundTrip<com.pass.contracts.internal.broker.AccountResetResult>("reset", "broker-virtual-server")
        roundTrip<BrokerQuote>("quote", "broker-upbit-server")
        roundTrip<BrokerOrderBook>("orderbook", "broker-upbit-server")
        roundTrip<com.pass.contracts.internal.trade.StrategyOrderRequest>("strategy-order-request", "trade-server")
        roundTrip<com.pass.contracts.internal.trade.StrategyOrderResult>("strategy-order-result", "trade-server")
        roundTrip<com.pass.contracts.internal.market.SubscriptionLeaseRequest>("subscriptions-lease", "market-server")
        roundTrip<com.pass.contracts.internal.market.SubscriptionLeaseResponse>("subscriptions-lease-result", "market-server")
        roundTrip<com.pass.contracts.internal.broker.BrokerBars>("bars", "broker-kis-server")
        roundTrip<com.pass.contracts.internal.market.MarketBars>("bars", "market-server")
        roundTrip<com.pass.contracts.internal.broker.CorporateActionApplyRequest>("corporate-action-apply", "broker-virtual-server")
        roundTrip<com.pass.contracts.internal.broker.CorporateActionApplyResult>("corporate-action-apply-result", "broker-virtual-server")
        roundTrip<com.pass.contracts.internal.broker.AccountCorporateActionsResponse>("corporate-actions", "broker-virtual-server")
    }

    @Test
    fun `amounts are written as plain strings`() {
        val balance = mapper.readValue<BalanceSnapshot>(ContractExamples.internal("broker-kis-server", "balance"))
        val json = mapper.readTree(mapper.writeValueAsString(balance))
        assertEquals("500", json.get("summary").get("cash").asString())
        assertEquals("2", json.get("holdings").get(0).get("quantity").asString())
        // Coin quantities keep all 8 decimals and never turn into exponent notation (06 6-14).
        val book = mapper.readValue<BrokerOrderBook>(ContractExamples.internal("broker-upbit-server", "orderbook"))
        assertEquals("0.00000001", mapper.readTree(mapper.writeValueAsString(book)).get("bids").get(1).get("quantity").asString())
        val tiny = BrokerPriceLevel.of(java.math.BigDecimal("1E-8"), java.math.BigDecimal("6.74e-05"))
        assertEquals("0.00000001" to "0.0000674", tiny.price to tiny.quantity)
        // 18단계: bar prices stay plain strings, and the trading day is a plain date (07 A15).
        val bars = mapper.readValue<com.pass.contracts.internal.market.MarketBars>(ContractExamples.internal("market-server", "bars"))
        val bar = mapper.readTree(mapper.writeValueAsString(bars)).get("bars").get(0)
        assertEquals("64448000.5" to "2026-12-12", bar.get("close").asString() to bar.get("tradingDate").asString())
    }
}
