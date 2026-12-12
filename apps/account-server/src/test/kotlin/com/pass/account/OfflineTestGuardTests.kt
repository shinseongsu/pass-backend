package com.pass.account

import java.net.InetAddress
import java.net.UnknownHostException
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

// build-logic points tests at gradle/test-hosts, so real KIS domains cannot even be resolved (AGENTS.md 4장).
class OfflineTestGuardTests {
    @Test
    fun `automated tests cannot reach the real KIS servers`() {
        for (host in listOf("openapi.koreainvestment.com", "openapivts.koreainvestment.com")) {
            assertThrows<UnknownHostException> { InetAddress.getByName(host) }
        }
    }
}
