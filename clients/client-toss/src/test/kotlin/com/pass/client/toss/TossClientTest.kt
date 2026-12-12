package com.pass.client.toss

import java.math.BigDecimal
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.jupiter.api.assertThrows
import tools.jackson.databind.json.JsonMapper

// Fake answers only; the Toss server is never called (06 6-13 테스트).
class TossClientTest {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val calls = mutableListOf<Triple<TossEndpoint, Map<String, String>, Map<String, String>?>>()
    private val answers = ArrayDeque<TossReply>()
    private val transport = TossTransport { endpoint, headers, query, form ->
        calls += Triple(endpoint, headers + query, form)
        if (endpoint == TossEndpoint.TOKEN) TossReply(200, mapper.readTree("""{"access_token":"t","token_type":"Bearer","expires_in":86400}"""), null)
        else answers.removeFirst()
    }
    private val client = TossClient(transport, { TossCredentials("id", "secret") })

    @Test
    fun `token is form encoded once and prices follow the getPrices example`() {
        answers += TossReply(200, mapper.readTree("""{"result":[{"symbol":"005930","timestamp":"2026-03-25T09:30:00.123+09:00","lastPrice":"72000","currency":"KRW"},
            {"symbol":"AAPL","timestamp":null,"lastPrice":"185.70","currency":"USD"}]}"""), null)
        val prices = client.prices(listOf("005930", "AAPL"))
        assertEquals(TossPrice("005930", BigDecimal("72000"), "KRW", Instant.parse("2026-03-25T00:30:00.123Z")), prices[0])
        assertNull(prices[1].timestamp)
        assertEquals(mapOf("grant_type" to "client_credentials", "client_id" to "id", "client_secret" to "secret"), calls[0].third)
        assertEquals("Bearer t", calls[1].second["Authorization"])
        assertEquals("005930,AAPL", calls[1].second["symbols"])
        answers += TossReply(200, mapper.readTree("""{"result":[]}"""), null)
        client.prices(listOf("005930"))
        assertEquals(1, calls.count { it.first == TossEndpoint.TOKEN })
    }

    @Test
    fun `429 keeps Retry-After, other failures are classified, bad symbols never leave`() {
        answers += TossReply(429, mapper.readTree("""{"error":{"code":"rate-limit-exceeded","message":"x"}}"""), 2)
        val limited = assertThrows<TossFailure> { client.prices(listOf("005930")) }
        assertEquals(TossErrorKind.RATE_LIMITED, limited.kind)
        assertEquals(2L, limited.retryAfterSeconds)
        assertEquals("rate-limit-exceeded", limited.code)
        answers += TossReply(500, mapper.readTree("""{"error":{"code":"maintenance"}}"""), null)
        assertEquals(TossErrorKind.UPSTREAM_HTTP_ERROR, assertThrows<TossFailure> { client.prices(listOf("005930")) }.kind)
        assertThrows<IllegalArgumentException> { client.prices(listOf("005930&x=1")) }
    }

    @Test
    fun `the transport refuses a body on anything but the token`() {
        val real = RestClientTossTransport(mapper, "http://127.0.0.1:9")
        assertThrows<IllegalArgumentException> { real.exchange(TossEndpoint.PRICES, emptyMap(), emptyMap(), mapOf("a" to "b")) }
    }
}
