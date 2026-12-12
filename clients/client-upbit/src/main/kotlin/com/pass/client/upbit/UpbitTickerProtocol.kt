package com.pass.client.upbit

import java.math.BigDecimal
import java.time.Instant
import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/**
 * One `ticker` message of the public WebSocket (upbit-docs `websocket-ticker`, DEFAULT format). Upbit sends numbers as
 * JSON numbers; they are read as exact decimals. `prev_closing_price`, `acc_trade_*` count from UTC 0시 (KST 09시).
 * [signedChangeRate] is a fraction (0.0064 = 0.64%). [marketState]: PREVIEW, ACTIVE or DELISTED.
 */
data class UpbitTickerFrame(
    val code: String,
    val tradePrice: BigDecimal,
    val prevClosingPrice: BigDecimal?,
    val openingPrice: BigDecimal?,
    val highPrice: BigDecimal?,
    val lowPrice: BigDecimal?,
    val signedChangePrice: BigDecimal?,
    val signedChangeRate: BigDecimal?,
    val tradeVolume: BigDecimal?,
    val accTradeVolume: BigDecimal?,
    val accTradePrice: BigDecimal?,
    val tradeTimestamp: Instant,
    val marketState: String?,
)

/** What a text or binary frame turned out to be. */
sealed interface UpbitWsMessage {
    data class Ticker(val frame: UpbitTickerFrame) : UpbitWsMessage

    /** `{"status":"UP"}` keep-alive, or anything else that is not a ticker. */
    data object Other : UpbitWsMessage

    /** `{"error":{"name":...}}` (websocket-guide 332~344줄); the server closes the connection after it. */
    data class Error(val name: String) : UpbitWsMessage
}

/** Request and message shapes of `wss://api.upbit.com/websocket/v1` (websocket-guide "Request 메시지 형식", websocket-ticker). */
object UpbitTickerProtocol {
    /** `[{"ticket":...},{"type":"ticker","codes":[...]},{"format":"DEFAULT"}]`. Codes are upper case KRW pairs. */
    fun request(mapper: JsonMapper, ticket: String, codes: List<String>): String = mapper.writeValueAsString(listOf(
        mapOf("ticket" to ticket), mapOf("type" to "ticker", "codes" to codes), mapOf("format" to "DEFAULT"),
    ))

    fun parse(mapper: JsonMapper, text: String): UpbitWsMessage {
        val node = try {
            mapper.readerFor(JsonNode::class.java).with(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS).readValue<JsonNode>(text)
        } catch (_: RuntimeException) {
            return UpbitWsMessage.Other
        }
        node.get("error")?.let { return UpbitWsMessage.Error(it.get("name")?.asString() ?: "UNKNOWN") }
        if (node.get("type")?.asString() != "ticker") return UpbitWsMessage.Other
        val code = node.get("code")?.takeIf { it.isString }?.asString() ?: return UpbitWsMessage.Other
        val price = node.decimal("trade_price")?.takeIf { it.signum() > 0 } ?: return UpbitWsMessage.Other
        val at = node.get("trade_timestamp")?.takeIf { it.isIntegralNumber }?.longValue() ?: return UpbitWsMessage.Other
        return UpbitWsMessage.Ticker(UpbitTickerFrame(code, price, node.decimal("prev_closing_price"), node.decimal("opening_price"),
            node.decimal("high_price"), node.decimal("low_price"), node.decimal("signed_change_price"), node.decimal("signed_change_rate"),
            node.decimal("trade_volume"), node.decimal("acc_trade_volume"), node.decimal("acc_trade_price"), Instant.ofEpochMilli(at),
            node.get("market_state")?.takeIf { it.isString }?.asString()))
    }

    private fun JsonNode.decimal(key: String): BigDecimal? {
        val value = get(key) ?: return null
        return when {
            value.isNumber -> value.decimalValue()
            value.isString -> value.asString().toBigDecimalOrNull()
            else -> null
        }
    }
}
