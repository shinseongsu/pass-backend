package com.pass.account.infrastructure.broker

import com.pass.account.application.AccountError
import com.pass.account.application.AccountFailure
import com.pass.contracts.ContractExamples
import com.pass.contracts.internal.InternalProblem
import com.pass.core.InvestEnvironment
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

// Receiving side of the broker contract: the shared JSON examples must turn into the same account view as before.
class BrokerAccountBalanceSourceTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val paths = mutableListOf<String>()

    private fun source(balance: () -> String) = BrokerAccountBalanceSource(object : InternalClient {
        override val target = "broker-kis-server"
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T {
            paths += path + query.entries.joinToString("&", "?") { "${it.key}=${it.value}" }.takeIf { query.isNotEmpty() }.orEmpty()
            val json = if (path.endsWith("/accounts")) ContractExamples.internal("broker-kis-server", "accounts") else balance()
            return mapper.readValue(json, type)
        }
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = error("not used")
    })

    private fun failing(failure: InternalCallFailure) = source { throw failure }

    @Test
    fun `the example balance maps to the account snapshot`() {
        val snapshot = source { ContractExamples.internal("broker-kis-server", "balance") }.read(InvestEnvironment.KR_DEMO, "t")
        assertEquals(listOf("/internal/v1/broker/accounts", "/internal/v1/broker/accounts/01936f5e-0000-7000-8000-000000000001/balance?environment=kr-demo"), paths)
        assertEquals("500", snapshot.summary.cash?.toPlainString())
        assertEquals("10.0000", snapshot.summary.profitRate?.toPlainString())
        assertEquals("KRW", snapshot.holdings.single().currency)
        assertEquals("2026-12-07T00:00:00Z", snapshot.updatedAt.toString())
    }

    @Test
    fun `an answer for another environment is rejected`() {
        val error = assertThrows<AccountFailure> {
            source { ContractExamples.internal("broker-kis-server", "balance") }.read(InvestEnvironment.US_DEMO, "t")
        }
        assertEquals(AccountError.INVALID_RESPONSE, error.error)
    }

    @Test
    fun `broker problems keep their code, message and broker code`() {
        val problem = mapper.readValue(ContractExamples.internal("broker-kis-server", "balance-problem"), InternalProblem::class.java)
        val failure = assertThrows<AccountFailure> {
            failing(InternalCallFailure(InternalFailureKind.FAILED, "broker-kis-server", 502, problem)).read(InvestEnvironment.KR_DEMO, "t")
        }
        assertEquals(AccountError.BROKER_REJECTED, failure.error)
        assertEquals("APBK0000", failure.brokerCode)
        assertEquals(problem.detail, failure.message)
    }

    @Test
    fun `transport failures become the existing user-facing errors`() {
        val cases = mapOf(
            InternalFailureKind.NOT_SENT to AccountError.UPSTREAM_UNREACHABLE,
            InternalFailureKind.UNKNOWN to AccountError.UPSTREAM_UNREACHABLE,
            InternalFailureKind.RATE_LIMITED to AccountError.RATE_LIMITED,
            InternalFailureKind.REJECTED to AccountError.INTERNAL_ERROR,
        )
        for ((kind, expected) in cases) {
            val failure = assertThrows<AccountFailure> { failing(InternalCallFailure(kind, "broker-kis-server")).read(InvestEnvironment.KR_DEMO, "t") }
            assertEquals(expected, failure.error)
        }
        val notFound = InternalProblem(title = "Not Found", status = 404, code = "ACCOUNT_NOT_FOUND")
        assertEquals(AccountError.CONFIGURATION_REQUIRED, assertThrows<AccountFailure> {
            failing(InternalCallFailure(InternalFailureKind.REJECTED, "broker-kis-server", 404, notFound)).read(InvestEnvironment.KR_DEMO, "t")
        }.error)
    }
}
