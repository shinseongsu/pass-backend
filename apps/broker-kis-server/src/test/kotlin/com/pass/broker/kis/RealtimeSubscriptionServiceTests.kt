package com.pass.broker.kis

import com.pass.broker.kis.application.BrokerEvents
import com.pass.broker.kis.application.BrokerFailure
import com.pass.broker.kis.application.RealtimeConnection
import com.pass.broker.kis.application.RealtimeHealth
import com.pass.broker.kis.application.RealtimeLog
import com.pass.broker.kis.application.RealtimeSink
import com.pass.broker.kis.application.RealtimeSubscriptionService
import com.pass.broker.kis.domain.RealtimeChannel
import com.pass.contracts.event.BrokerHealthPayload
import com.pass.contracts.event.BrokerQuotePayload
import com.pass.contracts.internal.broker.BrokerSubscriptionItem
import com.pass.contracts.internal.broker.BrokerSubscriptionRequest
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.jupiter.api.assertThrows

class RealtimeSubscriptionServiceTests {
    private val sent = mutableListOf<String>()
    private val quotes = mutableListOf<Pair<String, BrokerQuotePayload>>()
    private val healths = mutableListOf<BrokerHealthPayload>()
    private var up = true
    private val connection = object : RealtimeConnection {
        lateinit var sink: RealtimeSink
        override val connected get() = up
        override val lastFrameAt: Instant? = null
        override var generation = 1L
        override val upstream = "FAKE"
        override fun attach(sink: RealtimeSink) { this.sink = sink }
        override fun send(channel: RealtimeChannel, symbol: String, register: Boolean): Boolean {
            sent += "${if (register) "+" else "-"}$channel:$symbol"
            return up
        }
    }
    private val events = object : BrokerEvents {
        override fun quote(environment: String, payload: BrokerQuotePayload) { quotes += environment to payload }
        override fun health(environment: String, version: Long, payload: BrokerHealthPayload) { healths += payload }
    }
    private val service = RealtimeSubscriptionService(connection, events, RealtimeHealth(events, { "FAKE" }, Clock.systemUTC()), RealtimeLog(), 2)

    private fun item(symbol: String, market: String = "DOMESTIC", channel: String = "QUOTE", exchange: String? = null) =
        BrokerSubscriptionItem(market, exchange, symbol, channel)

    private fun replace(vararg items: BrokerSubscriptionItem) = service.replace(BrokerSubscriptionRequest("market-server", items.toList()))

    @Test
    fun `only the difference is sent and confirmations make items active`() {
        replace(item("005930"), item("000660"))
        assertEquals(listOf("+QUOTE:005930", "+QUOTE:000660"), sent)
        connection.sink.answered(RealtimeChannel.QUOTE, "005930", ok = true, unsubscribed = false, code = "OPSP0000")
        sent.clear()
        val answer = replace(item("005930"), item("035720"))
        assertEquals(listOf("-QUOTE:000660", "+QUOTE:035720"), sent)
        assertEquals(listOf("ACTIVE", "PENDING"), answer.items.map { it.status })
        assertEquals(2, answer.used)
        // The same list again sends nothing (멱등).
        sent.clear()
        replace(item("005930"), item("035720"))
        assertEquals(emptyList(), sent)
    }

    @Test
    fun `over the limit is refused, overseas is polled, overseas order book is unsupported`() {
        val answer = replace(item("005930"), item("000660"), item("035720"), item("AAPL", "OVERSEAS", exchange = "NAS"),
            item("AAPL", "OVERSEAS", "ORDERBOOK", "NAS"))
        assertEquals(listOf("PENDING", "PENDING", "REJECTED_LIMIT", "POLLING", "FAILED"), answer.items.map { it.status })
        assertEquals("UNSUPPORTED_IN_ENVIRONMENT", answer.items.last().reason)
        assertEquals(1, service.pollingItems().size)
        assertThrows<BrokerFailure> { replace(item("../x")) }
    }

    @Test
    fun `a reconnect registers everything again and reports health`() {
        replace(item("005930"), item("005930", channel = "ORDERBOOK"))
        connection.sink.answered(RealtimeChannel.QUOTE, "005930", true, false, null)
        connection.sink.disconnected("CLOSED_1006")
        assertEquals("DOWN", healths.last().status)
        assertEquals(listOf("PENDING", "PENDING"), service.status().items.map { it.status })
        sent.clear()
        connection.sink.connected()
        assertEquals(emptyList(), sent, "already sent on this session")
        connection.generation = 2
        connection.sink.connected()
        assertEquals(listOf("+QUOTE:005930", "+ORDERBOOK:005930"), sent)
        assertEquals("UP", healths.last().status)
        connection.sink.answered(RealtimeChannel.ORDERBOOK, "005930", false, false, "OPSP8996")
        assertEquals("OPSP8996", service.status().items.last().reason)
    }

    @Test
    fun `received ticks get a growing sequence and the market's environment`() {
        val tick = BrokerQuotePayload("KIS", "DOMESTIC", "KRX", "005930", "STREAM", "PAPER", BigDecimal.TEN, null, null, null, null,
            null, null, Instant.EPOCH, Instant.EPOCH, false, 0)
        connection.sink.received(tick)
        connection.sink.received(tick)
        assertEquals(listOf("kr-demo" to 1L, "kr-demo" to 2L), quotes.map { it.first to it.second.sequence })
    }
}
