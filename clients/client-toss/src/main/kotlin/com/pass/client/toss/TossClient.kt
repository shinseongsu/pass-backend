package com.pass.client.toss

import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import tools.jackson.databind.JsonNode

/** One PriceResponse. Toss gives no base price or change (04 2-1), so none is made up here. */
data class TossPrice(val symbol: String, val lastPrice: BigDecimal, val currency: String, val timestamp: Instant?)

/**
 * Token and current prices. issueOAuth2Token: one valid token per client, re-issuing cancels the old one at once, so
 * exactly one holder (this class in broker-toss-server) keeps it in memory and renews it 60 s before `expires_in` ends.
 */
class TossClient(private val transport: TossTransport, private val credentials: () -> TossCredentials, private val clock: Clock = Clock.systemUTC()) {
    private var token: Pair<String, Instant>? = null

    @Synchronized
    fun accessToken(): String {
        token?.takeIf { it.second.isAfter(clock.instant().plusSeconds(60)) }?.let { return it.first }
        val c = credentials()
        val reply = transport.exchange(TossEndpoint.TOKEN, emptyMap(), emptyMap(),
            mapOf("grant_type" to "client_credentials", "client_id" to c.clientId, "client_secret" to c.clientSecret))
        // OAuth errors use their own shape (OAuth2ErrorResponse), not the `error` envelope.
        if (reply.status == 429) throw TossFailure(TossErrorKind.RATE_LIMITED, null, reply.retryAfter)
        val body = reply.body
        val value = body?.get("access_token")?.takeIf { it.isString }?.asString()
        val seconds = body?.get("expires_in")?.takeIf { it.isNumber }?.asLong()
        if (reply.status != 200 || value.isNullOrBlank() || seconds == null) throw TossFailure(TossErrorKind.AUTHENTICATION_FAILED)
        token = value to clock.instant().plusSeconds(seconds)
        return value
    }

    /** getPrices for up to 200 symbols (`005930`, `AAPL`). A 401 drops the token and asks once more. */
    fun prices(symbols: List<String>): List<TossPrice> {
        require(symbols.isNotEmpty() && symbols.size <= MAX_SYMBOLS && symbols.all { it.matches(SYMBOL) }) { "1~200 symbols, [A-Za-z0-9.-]" }
        var reply = get(symbols)
        if (reply.status == 401) {
            synchronized(this) { token = null }
            reply = get(symbols)
        }
        if (reply.status == 429) throw TossFailure(TossErrorKind.RATE_LIMITED, code(reply.body), reply.retryAfter)
        if (reply.status != 200) throw TossFailure(TossErrorKind.UPSTREAM_HTTP_ERROR, code(reply.body))
        val rows = reply.body?.get("result")?.takeIf { it.isArray } ?: throw TossFailure(TossErrorKind.INVALID_RESPONSE)
        return rows.mapNotNull { row ->
            val price = row.text("lastPrice")?.toBigDecimalOrNull() ?: return@mapNotNull null
            TossPrice(row.text("symbol") ?: return@mapNotNull null, price, row.text("currency") ?: return@mapNotNull null,
                row.text("timestamp")?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() })
        }
    }

    private fun get(symbols: List<String>) =
        transport.exchange(TossEndpoint.PRICES, mapOf("Authorization" to "Bearer ${accessToken()}"), mapOf("symbols" to symbols.joinToString(",")), null)

    private fun code(body: JsonNode?) = body?.get("error")?.text("code")

    private fun JsonNode.text(key: String): String? = get(key)?.takeIf { it.isString }?.asString()

    private companion object {
        const val MAX_SYMBOLS = 200
        val SYMBOL = Regex("[A-Za-z0-9.\\-]{1,20}")
    }
}
