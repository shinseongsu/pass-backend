package com.pass.account.infrastructure.broker

import com.pass.account.application.AccountFailure
import com.pass.contracts.ContractExamples
import com.pass.contracts.internal.InternalProblem
import com.pass.contracts.internal.broker.AccountResetResult
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import tools.jackson.databind.json.JsonMapper

/** 결정 B4: account-server's reset call to broker-virtual, and how its refusals reach the screen. */
class BrokerVirtualResetTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val account = "01a2a0e0-0000-7000-8000-00000000a001"

    private fun source(answer: (String) -> Any) = BrokerVirtualSource(object : InternalClient {
        override val target = "broker-virtual-server"
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T = error("unused")
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = type.cast(answer(path))
    })

    private fun refused(status: Int, code: String) = InternalCallFailure(InternalFailureKind.REJECTED, "broker-virtual-server", status,
        InternalProblem(title = code, status = status, code = code))

    @Test
    fun `the reset goes to the account's own path and reads the shared answer`() {
        var called = ""
        val result = source { path ->
            called = path
            mapper.readValue(ContractExamples.internal("broker-virtual-server", "reset"), AccountResetResult::class.java)
        }.reset(account)
        assertEquals("/internal/v1/broker/accounts/$account/reset", called)
        assertEquals(2, result.generation)
    }

    @Test
    fun `broker-virtual's 409 codes become the screen's refusals, anything else stays a failure`() {
        for (code in listOf("RESET_MARKET_OPEN", "RESET_ALREADY_TODAY", "ACCOUNT_CLOSED")) {
            val failure = assertFailsWith<AccountFailure> { source { throw refused(409, code) }.reset(account) }
            assertEquals(code, failure.code)
        }
        assertEquals("ACCOUNT_NOT_FOUND", assertFailsWith<AccountFailure> { source { throw refused(404, "ACCOUNT_NOT_FOUND") }.reset(account) }.code)
        assertEquals("INTERNAL_ERROR", assertFailsWith<AccountFailure> { source { throw refused(409, "RESET_CONFLICT") }.reset(account) }.code)
        // A made-up ID never reaches the other server's path.
        assertEquals("ACCOUNT_NOT_FOUND", assertFailsWith<AccountFailure> { source { error("not called") }.reset("../admin") }.code)
    }
}
