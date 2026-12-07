package com.pass.account

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.mock.env.MockEnvironment

class CredentialResolverTests {
    private fun settings() = MockEnvironment()
        .withProperty("KIS_APP_KEY", "paper-test-key")
        .withProperty("KIS_APP_SECRET", "paper-test-secret")
        .withProperty("KIS_ACCOUNT_NO", "00000000")
        .withProperty("KIS_ACCOUNT_PRODUCT_CODE", "01")

    @Test
    fun `both paper markets resolve the shared configuration and preserve leading zeros`() {
        val resolver = CredentialResolver(settings())
        for (env in listOf(InvestEnvironment.KR_DEMO, InvestEnvironment.US_DEMO)) {
            val credentials = resolver.resolve(env)
            assertEquals("paper-test-key", credentials.appKey)
            assertEquals("paper-test-secret", credentials.appSecret)
            assertEquals("00000000", credentials.account)
            assertEquals("01", credentials.product)
        }
    }

    @Test
    fun `paper settings never enable either live market`() {
        val resolver = CredentialResolver(settings())
        for (env in listOf(InvestEnvironment.KR_LIVE, InvestEnvironment.US_LIVE)) {
            val failure = assertThrows<AccountFailure> { resolver.resolve(env) }
            assertEquals("CONFIGURATION_REQUIRED", failure.code)
        }
    }

    @Test
    fun `missing credentials or account fail without exposing configured values`() {
        for (name in listOf("KIS_APP_KEY", "KIS_APP_SECRET", "KIS_ACCOUNT_NO")) {
            val resolver = CredentialResolver(settings().withProperty(name, ""))
            for (env in listOf(InvestEnvironment.KR_DEMO, InvestEnvironment.US_DEMO)) {
                val failure = assertThrows<AccountFailure> { resolver.resolve(env) }
                assertEquals("CONFIGURATION_REQUIRED", failure.code)
                for (value in listOf("paper-test-key", "paper-test-secret", "00000000")) {
                    assertFalse(failure.message.contains(value))
                }
            }
        }
    }

    @Test
    fun `missing or malformed account fields fail before broker access`() {
        val invalid = listOf(
            "KIS_ACCOUNT_PRODUCT_CODE" to "",
            "KIS_ACCOUNT_PRODUCT_CODE" to "1",
            "KIS_ACCOUNT_PRODUCT_CODE" to "ab",
            "KIS_ACCOUNT_NO" to "0000000",
            "KIS_ACCOUNT_NO" to "abcdefgh",
        )
        for ((name, value) in invalid) {
            val resolver = CredentialResolver(settings().withProperty(name, value))
            for (env in listOf(InvestEnvironment.KR_DEMO, InvestEnvironment.US_DEMO)) {
                val failure = assertThrows<AccountFailure> { resolver.resolve(env) }
                assertEquals("CONFIGURATION_INVALID", failure.code)
            }
        }
    }
}
