package com.pass.broker.kis

import com.pass.broker.kis.infrastructure.account.EnvAccountBindings
import com.pass.broker.kis.infrastructure.kis.KisClientConfiguration
import com.pass.client.kis.KisCredentialResolver
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.assertThrows
import org.springframework.mock.env.MockEnvironment

class BrokerKisSettingsTests {
    private val noKeys = KisCredentialResolver { null }

    @Test
    fun `a configured account id is stable across restarts, a missing one is generated`() {
        val fixed = "01936f5e-0000-7000-8000-00000000a001"
        val settings = MockEnvironment().withProperty("pass.broker.kis.account-id", fixed)
        repeat(2) { assertEquals(setOf(fixed), EnvAccountBindings(settings, noKeys).all().map { it.accountId }.toSet()) }
        val first = EnvAccountBindings(MockEnvironment(), noKeys).all().first().accountId
        assertNotEquals(first, EnvAccountBindings(MockEnvironment(), noKeys).all().first().accountId)
        assertThrows<IllegalStateException> { EnvAccountBindings(MockEnvironment().withProperty("pass.broker.kis.account-id", "not-a-uuid"), noKeys) }
    }

    @Test
    fun `the fake broker address is accepted only with the local or test profile`() {
        val config = KisClientConfiguration()
        for (profile in listOf("local", "test")) {
            assertTrue(config.kisBaseUrls("http://127.0.0.1:8099", MockEnvironment().apply { setActiveProfiles(profile) }).overridden)
        }
        for (profiles in listOf(emptyArray(), arrayOf("prod"), arrayOf("dev"))) {
            assertThrows<IllegalStateException> { config.kisBaseUrls("http://127.0.0.1:8099", MockEnvironment().apply { setActiveProfiles(*profiles) }) }
        }
    }
}
