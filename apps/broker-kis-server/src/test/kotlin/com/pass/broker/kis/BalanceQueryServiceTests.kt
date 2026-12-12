package com.pass.broker.kis

import com.pass.broker.kis.application.AccountBindings
import com.pass.broker.kis.application.BalanceQueryService
import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.BrokerGateway
import com.pass.broker.kis.domain.AccountBinding
import com.pass.broker.kis.application.BrokerLog
import com.pass.contracts.internal.broker.BalanceSnapshot
import com.pass.contracts.internal.broker.BalanceSummary
import com.pass.contracts.internal.broker.BrokerErrorCode
import com.pass.core.Broker
import com.pass.core.Currency
import com.pass.core.InvestEnvironment
import com.pass.core.Market
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows

class BalanceQueryServiceTests {
    private val id = "01936f5e-0000-7000-8000-000000000001"
    private val bindings = object : AccountBindings {
        override fun all() = listOf(AccountBinding(id, InvestEnvironment.KR_DEMO, Market.DOMESTIC, Currency.KRW, true))
    }
    private var calls = 0
    private fun service(answer: (AccountBinding) -> BalanceSnapshot) = BalanceQueryService(object : BrokerGateway {
        override val broker = Broker.KIS
        override fun balance(binding: AccountBinding): BalanceSnapshot { calls++; return answer(binding) }
        override fun quote(environment: InvestEnvironment, exchange: String?, symbol: String): Nothing = error("unused")
    }, bindings, BrokerLog())
    private fun snapshot(env: String) = BalanceSnapshot(env, Broker.KIS, Instant.EPOCH, Currency.KRW, BalanceSummary(null, null, null, null, null), emptyList())

    @Test
    fun `bad, live and unknown requests are refused before the broker is called`() {
        val service = service { snapshot("kr-demo") }
        val cases = listOf(null to BrokerErrorCode.INVALID_ENVIRONMENT, "KR-DEMO" to BrokerErrorCode.INVALID_ENVIRONMENT,
            "kr-live" to BrokerErrorCode.CONFIGURATION_REQUIRED, "us-demo" to BrokerErrorCode.ACCOUNT_NOT_FOUND)
        for ((env, code) in cases) assertEquals(code, assertThrows<BrokerFailure> { service.balance(id, env) }.code)
        assertEquals(BrokerErrorCode.ACCOUNT_NOT_FOUND, assertThrows<BrokerFailure> { service.balance("other", "kr-demo") }.code)
        assertEquals(0, calls)
    }

    @Test
    fun `wrong-environment answers and unexpected errors are hidden behind codes`() {
        assertEquals(BrokerErrorCode.INVALID_RESPONSE, assertThrows<BrokerFailure> { service { snapshot("us-demo") }.balance(id, "kr-demo") }.code)
        val failure = assertThrows<BrokerFailure> { service { error("test-secret") }.balance(id, "kr-demo") }
        assertEquals(BrokerErrorCode.INTERNAL_ERROR, failure.code)
        assertEquals(null, failure.detail)
        assertEquals("kr-demo", service { snapshot("kr-demo") }.balance(id, "kr-demo").environment)
    }
}
