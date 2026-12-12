package com.pass.account.presentation

import com.pass.account.application.AccountError
import com.pass.account.application.AccountBalanceSource
import com.pass.account.application.AccountFailure
import com.pass.account.application.BrokerKeyOwners
import com.pass.support.internalapi.InternalAuthFilter
import com.pass.account.application.QueryAccountService
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.AccountSummary
import com.pass.account.domain.Holding
import com.pass.core.InvestEnvironment
import com.pass.account.application.AccountLog
import java.math.BigDecimal
import java.time.Instant
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import org.mockito.Mockito.*
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get
import org.springframework.test.web.servlet.setup.MockMvcBuilders
import org.springframework.test.web.servlet.setup.StandaloneMockMvcBuilder
import tools.jackson.databind.json.JsonMapper

class AccountControllerTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private fun mvc(read: (InvestEnvironment, String) -> AccountSnapshot) = run {
        val balances = mock(AccountBalanceSource::class.java)
        doAnswer { call -> read(call.getArgument(0), call.getArgument(1)) }
            .`when`(balances).read(any(InvestEnvironment::class.java) ?: InvestEnvironment.KR_DEMO, anyString() ?: "")
        MockMvcBuilders.standaloneSetup(AccountController(QueryAccountService(balances, mock(AccountLog::class.java)), BrokerKeyOwners(listOf(OWNER))))
            .defaultRequest<StandaloneMockMvcBuilder>(get("/").requestAttr(InternalAuthFilter.USER_ATTRIBUTE, OWNER)).build()
    }

    @Test
    fun `only the configured key owner sees the broker balance, everyone else gets 404 without reaching an adapter`() {
        val api = mvc { _, _ -> error("adapter must not be called") }
        for (user in listOf(null, "", "00000000-0000-0000-0000-000000000002")) {
            val request = get("/api/account").param("environment", "kr-demo")
            request.requestAttr(InternalAuthFilter.USER_ATTRIBUTE, user ?: "")
            val response = api.perform(request).andReturn().response
            assertEquals(404, response.status)
            assertEquals("NOT_FOUND", mapper.readTree(response.contentAsString).get("code").asString())
        }
        assertFalse(BrokerKeyOwners(listOf(" ", "")).isOwner(""))
        assertTrue(BrokerKeyOwners(listOf(" $OWNER ")).isOwner(OWNER))
    }

    companion object { const val OWNER = "00000000-0000-0000-0000-000000000001" }

    @Test
    fun `account endpoint keeps decimal strings and existing frontend response fields`() {
        val holding = Holding("TEST", "테스트", "NASD", "USD", BigDecimal.ONE, BigDecimal.ONE,
            "0.1".toBigDecimal(), "0.2".toBigDecimal(), "0.1".toBigDecimal(), "0.2".toBigDecimal(),
            "0.1".toBigDecimal(), "100".toBigDecimal(), null)
        val response = mvc { env, _ -> AccountSnapshot(env, Instant.EPOCH, AccountSummary.fromHoldings(listOf(holding)), listOf(holding)) }
            .perform(get("/api/account").param("environment", "us-demo")).andReturn().response
        assertEquals(200, response.status)
        assertEquals("no-store", response.getHeader("Cache-Control"))
        assertTrue(Regex("[0-9a-f]{32}").matches(response.getHeader("X-Request-Id").orEmpty()))
        val json = mapper.readTree(response.contentAsString)
        assertEquals(setOf("environment", "currency", "updatedAt", "summary", "holdings", "notices"), json.propertyNames().toSet())
        assertEquals("us-demo", json.get("environment").asString())
        assertEquals("USD", json.get("currency").asString())
        val summary = json.get("summary")
        assertEquals(setOf("valuation", "purchaseAmount", "profit", "profitRate", "cash", "totalAssets"), summary.propertyNames().toSet())
        assertEquals("0.2", summary.get("valuation").asString())
        assertEquals("100.0000", summary.get("profitRate").asString())
        assertTrue(summary.get("cash").isNull)
        assertTrue(summary.get("totalAssets").isNull)
        val row = json.get("holdings").get(0)
        assertEquals(setOf("id", "symbol", "name", "exchange", "currency", "quantity", "availableQuantity", "averagePrice", "currentPrice", "purchaseAmount", "valuation", "profit", "profitRate", "priceChangeRate"), row.propertyNames().toSet())
        assertEquals("us-demo-0", row.get("id").asString())
        assertEquals("1", row.get("quantity").asString())
        assertEquals(3, json.get("notices").size())
    }

    @Test
    fun `invalid and live environments return safe HTTP errors without reaching an adapter`() {
        val api = mvc { _, _ -> error("adapter must not be called") }
        for ((env, status) in listOf(null to 400, "unknown" to 400, "kr-live" to 503, "us-live" to 503)) {
            val request = get("/api/account")
            if (env != null) request.param("environment", env)
            val response = api.perform(request).andReturn().response
            assertEquals(status, response.status)
            val error = mapper.readTree(response.contentAsString)
            assertEquals(response.getHeader("X-Request-Id"), error.get("requestId").asString())
            assertEquals(response.getHeader("X-Request-Id"), error.get("traceId").asString())
            assertEquals("no-store", response.getHeader("Cache-Control"))
        }
    }

    @Test
    fun `application failures map to HTTP statuses without exposing broker metadata`() {
        val statuses = mapOf(AccountError.CONFIGURATION_INVALID to 503, AccountError.BROKER_REJECTED to 502,
            AccountError.RATE_LIMITED to 429, AccountError.INTERNAL_ERROR to 500)
        for ((error, status) in statuses) {
            val response = mvc { _, _ -> throw AccountFailure(error, brokerCode = "APBK0000") }
                .perform(get("/api/account").param("environment", "kr-demo")).andReturn().response
            assertEquals(status, response.status)
            val body = mapper.readTree(response.contentAsString)
            assertEquals(setOf("code", "message", "traceId", "requestId"), body.propertyNames().toSet())
            assertEquals(error.name, body.get("code").asString())
            assertFalse(response.contentAsString.contains("APBK0000"))
        }
        val unexpected = mvc { _, _ -> error("test-secret 00000000") }
            .perform(get("/api/account").param("environment", "kr-demo")).andReturn().response
        assertEquals(500, unexpected.status)
        assertFalse(unexpected.contentAsString.contains("test-secret"))
        assertFalse(unexpected.contentAsString.contains("00000000"))
    }
}
