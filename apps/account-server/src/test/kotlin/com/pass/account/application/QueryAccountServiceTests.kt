package com.pass.account.application

import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.AccountSummary
import com.pass.core.InvestEnvironment
import java.time.Instant
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito.*

class QueryAccountServiceTests {
    private fun snapshot(env: InvestEnvironment) = AccountSnapshot(env, Instant.EPOCH, AccountSummary.fromHoldings(emptyList()), emptyList())

    @Test
    fun `missing invalid and live environments never invoke the broker adapter`() {
        val balances = mock(AccountBalanceSource::class.java)
        val audit = mock(AccountLog::class.java)
        val service = QueryAccountService(balances, audit)
        for (id in listOf(null, "", "live", "KR-DEMO", "kr-live", "us-live")) {
            val error = assertThrows<AccountFailure> { service.query(id, "test-request") }
            assertEquals(if (id?.endsWith("-live") == true) AccountError.CONFIGURATION_REQUIRED else AccountError.INVALID_ENVIRONMENT, error.error)
        }
        verifyNoInteractions(balances)
    }

    @Test
    fun `both paper markets pass their environment and request identifier unchanged`() {
        for (env in listOf(InvestEnvironment.KR_DEMO, InvestEnvironment.US_DEMO)) {
            val expected = snapshot(env)
            val audit = mock(AccountLog::class.java)
            val balances = mock(AccountBalanceSource::class.java)
            `when`(balances.read(env, "test-request")).thenReturn(expected)
            val service = QueryAccountService(balances, audit)
            assertSame(expected, service.query(env.id, "test-request"))
            verify(balances).read(env, "test-request")
            val ordered = inOrder(audit)
            ordered.verify(audit).event("test-request", env, "account.start", "started")
            ordered.verify(audit).event("test-request", env, "account.complete", "success")
        }
    }

    @Test
    fun `a snapshot from another environment is rejected`() {
        val balances = mock(AccountBalanceSource::class.java)
        `when`(balances.read(InvestEnvironment.KR_DEMO, "test-request")).thenReturn(snapshot(InvestEnvironment.US_DEMO))
        val service = QueryAccountService(balances, mock(AccountLog::class.java))
        assertEquals(AccountError.INVALID_RESPONSE, assertThrows<AccountFailure> { service.query("kr-demo", "test-request") }.error)
    }

    @Test
    fun `known failures retain their code and unexpected exception details are discarded`() {
        val known = AccountFailure(AccountError.BROKER_REJECTED, brokerCode = "APBK0000")
        val audit = mock(AccountLog::class.java)
        val balances = mock(AccountBalanceSource::class.java)
        `when`(balances.read(InvestEnvironment.KR_DEMO, "test-request")).thenThrow(known)
        val service = QueryAccountService(balances, audit)
        assertSame(known, assertThrows<AccountFailure> { service.query("kr-demo", "test-request") })
        verify(audit).event("test-request", InvestEnvironment.KR_DEMO, "account.failed", "failed", code = "BROKER_REJECTED", brokerCode = "APBK0000")
        doThrow(IllegalStateException("test-secret")).`when`(balances).read(InvestEnvironment.KR_DEMO, "test-request")
        val failure = assertThrows<AccountFailure> { service.query("kr-demo", "test-request") }
        assertEquals(AccountError.INTERNAL_ERROR, failure.error)
        assertFalse(failure.message.contains("test-secret"))
        assertNull(failure.cause)
    }
}
