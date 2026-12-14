package com.pass.notification

import com.pass.contracts.ContractExamples
import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.TradeOrderPayload
import com.pass.notification.application.EventMessages
import com.pass.notification.application.GrafanaAlert
import com.pass.notification.application.GrafanaAlerts
import com.pass.notification.application.GrafanaWebhook
import com.pass.notification.domain.Audience
import com.pass.notification.domain.RetryRules
import com.pass.notification.domain.TemplateCode
import com.pass.support.kafka.EventReader
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import tools.jackson.databind.json.JsonMapper

/** 07 B7·B12 단위: the shared event examples become the right message (계약: 받는 쪽), retries back off, Grafana keys. */
class MessagesTests {
    private val reader = EventReader(JsonMapper.builder().findAndAddModules().build())
    private val now = Instant.parse("2026-12-10T01:00:00Z")

    @Test
    fun `a fill example is a user message with the symbol, quantity and price, never the account`() {
        val read = reader.read(ContractExamples.event("broker.execution.fill", 1), "broker.execution")
        val payload = read.envelope.payload as BrokerExecutionPayload
        val message = EventMessages.execution(read.envelope, payload)!!
        assertEquals(Audience.USER, message.audience)
        assertEquals(payload.userId, message.userId)
        assertEquals(TemplateCode.EXECUTION_FILLED, message.template)
        assertEquals("exec:${payload.orderId}:${payload.executionNo}", message.dedupeKey)
        assert(message.text.startsWith(payload.symbol)) { message.text }
        assert(!message.text.contains(payload.accountId)) { "account ID in text" }
    }

    @Test
    fun `a coin fill shows the coin amount in its own unit, a stock fill in shares`() {
        val read = reader.read(ContractExamples.event("broker.execution.fill", 1), "broker.execution")
        val stock = read.envelope.payload as BrokerExecutionPayload
        val coin = stock.copy(market = "CRYPTO", exchange = "UPBIT", symbol = "KRW-BTC", fillQuantity = java.math.BigDecimal("0.00015486"),
            fillPrice = java.math.BigDecimal("64605000"), currency = "KRW", side = "SELL")
        assertEquals("KRW-BTC 0.00015486 BTC 매도 체결 (64,605,000원)", EventMessages.execution(read.envelope, coin)!!.text)
        assert(EventMessages.execution(read.envelope, stock)!!.text.contains("주 ")) { "stock fill keeps shares" }
    }

    @Test
    fun `reject codes users met in a real run read as words, not codes`() {
        val read = reader.read(ContractExamples.event("trade.order.filled", 1), "trade.order-event")
        val order = read.envelope.payload as TradeOrderPayload
        for (code in listOf("FX_UNAVAILABLE", "ORDER_AMOUNT_TOO_SMALL", "STRATEGY_ORDER_AMOUNT_EXCEEDED", "CONCENTRATION_EXCEEDED")) {
            val text = EventMessages.order(read.envelope, order.copy(status = "REJECTED", rejectCode = code))!!.text
            assert(!text.contains("사유 코드")) { text }
        }
        // The kill switch is refused by trade itself: no code, only the kind.
        val killed = EventMessages.order(read.envelope, order.copy(status = "REJECTED", rejectCode = null, rejectKind = "KILL_SWITCH"))!!.text
        assert(killed.endsWith("주문 거부: 긴급 정지 중")) { killed }
    }

    @Test
    fun `only rejected and unknown orders send something`() {
        val read = reader.read(ContractExamples.event("trade.order.filled", 1), "trade.order-event")
        val filled = read.envelope.payload as TradeOrderPayload
        assertNull(EventMessages.order(read.envelope, filled))
        val rejected = EventMessages.order(read.envelope, filled.copy(status = "REJECTED", rejectCode = "PRICE_TOO_FAR"))!!
        assertEquals("order:${filled.orderId}:REJECTED", rejected.dedupeKey)
        assert(rejected.text.endsWith("주문 거부: 현재가와 차이가 큰 가격")) { rejected.text }
        val unknown = EventMessages.order(read.envelope, filled.copy(status = "UNKNOWN"))!!
        assert(unknown.text.contains(filled.orderId.takeLast(6))) { unknown.text }
    }

    @Test
    fun `retries wait 1, 2, 4, 8 minutes and stop after five tries`() {
        assertEquals(now.plusSeconds(60), RetryRules.nextAttempt(1, now))
        assertEquals(now.plusSeconds(480), RetryRules.nextAttempt(4, now))
        assertNull(RetryRules.nextAttempt(5, now))
    }

    @Test
    fun `a grafana alert and its resolution are two messages, a repeat is the same key`() {
        fun alert(status: String) = GrafanaAlert(status, mapOf("alertname" to "결과 불명 30분 넘은 주문", "severity" to "critical"),
            mapOf("summary" to "확인 필요"), "2026-12-10T01:00:00Z", "abc123")
        val firing = GrafanaAlerts.messages(GrafanaWebhook(listOf(alert("firing"))), now).single()
        val again = GrafanaAlerts.messages(GrafanaWebhook(listOf(alert("firing"))), now).single()
        val resolved = GrafanaAlerts.messages(GrafanaWebhook(listOf(alert("resolved"))), now).single()
        assertEquals(firing.dedupeKey, again.dedupeKey)
        assert(firing.dedupeKey != resolved.dedupeKey)
        assertEquals("[발생] 결과 불명 30분 넘은 주문 — 확인 필요", firing.text)
        assertEquals(Audience.OPERATOR, firing.audience)
    }
}

class WebhookTokenTests {
    @Test
    fun `only the configured bearer token passes, and no token configured refuses all`() {
        val token = com.pass.notification.application.WebhookToken("t".repeat(32))
        assertEquals(true, token.accepts("Bearer " + "t".repeat(32)))
        assertEquals(false, token.accepts("t".repeat(32)))
        assertEquals(false, token.accepts("Bearer " + "t".repeat(31)))
        assertEquals(false, token.accepts(null))
        assertEquals(false, com.pass.notification.application.WebhookToken("").accepts("Bearer "))
        assertEquals(false, com.pass.notification.application.WebhookToken("short").accepts("Bearer short"))
    }
}
