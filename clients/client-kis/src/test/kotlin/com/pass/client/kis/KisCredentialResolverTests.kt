package com.pass.client.kis

import com.pass.core.InvestEnvironment
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.mock.env.MockEnvironment

class KisCredentialResolverTests {
    private fun settings() = MockEnvironment()
        .withProperty("KIS_APP_KEY", "paper-test-key")
        .withProperty("KIS_APP_SECRET", "paper-test-secret")
        .withProperty("KIS_ACCOUNT_NO", "00000000")
        .withProperty("KIS_ACCOUNT_PRODUCT_CODE", "01")

    @Test
    fun `both paper markets resolve the shared configuration and preserve leading zeros`() {
        val resolver = KisCredentialResolver(settings()::getProperty)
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
        val resolver = KisCredentialResolver(settings()::getProperty)
        for (env in listOf(InvestEnvironment.KR_LIVE, InvestEnvironment.US_LIVE)) {
            val failure = assertThrows<KisFailure> { resolver.resolve(env) }
            assertEquals("CONFIGURATION_REQUIRED", failure.kind.name)
        }
    }

    @Test
    fun `missing credentials or account fail without exposing configured values`() {
        for (name in listOf("KIS_APP_KEY", "KIS_APP_SECRET", "KIS_ACCOUNT_NO")) {
            val resolver = KisCredentialResolver(settings().withProperty(name, "")::getProperty)
            for (env in listOf(InvestEnvironment.KR_DEMO, InvestEnvironment.US_DEMO)) {
                val failure = assertThrows<KisFailure> { resolver.resolve(env) }
                assertEquals("CONFIGURATION_REQUIRED", failure.kind.name)
                for (value in listOf("paper-test-key", "paper-test-secret", "00000000")) {
                    assertFalse(failure.detail.contains(value))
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
            val resolver = KisCredentialResolver(settings().withProperty(name, value)::getProperty)
            for (env in listOf(InvestEnvironment.KR_DEMO, InvestEnvironment.US_DEMO)) {
                val failure = assertThrows<KisFailure> { resolver.resolve(env) }
                assertEquals("CONFIGURATION_INVALID", failure.kind.name)
            }
        }
    }
}
