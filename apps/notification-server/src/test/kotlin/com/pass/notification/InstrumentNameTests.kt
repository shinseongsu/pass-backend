package com.pass.notification

import com.pass.contracts.ContractExamples
import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.TradeOrderPayload
import com.pass.notification.application.EventMessages
import com.pass.notification.application.port.InstrumentNames
import com.pass.notification.infrastructure.instrument.InstrumentNameClient
import com.pass.support.internalapi.InternalCallFailure
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.InternalFailureKind
import com.pass.support.kafka.EventReader
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import tools.jackson.databind.json.JsonMapper

/** 결정 A4: user messages say "삼성전자(005930)"; without a name (unknown, instrument down) the code alone. */
class InstrumentNameTests {
    private val reader = EventReader(JsonMapper.builder().findAndAddModules().build())
    private val samsung = InstrumentNames { exchange, symbol -> if (exchange == "KRX" && symbol == "005930") "삼성전자" else null }

    @Test
    fun `fill and rejected messages carry the name and the code`() {
        val fill = reader.read(ContractExamples.event("broker.execution.fill", 1), "broker.execution")
        val text = EventMessages.execution(fill.envelope, fill.envelope.payload as BrokerExecutionPayload, samsung)!!.text
        assertEquals("삼성전자(005930) 10주 매수 체결 (70,000원)", text)
        assertEquals("005930 10주 매수 체결 (70,000원)",
            EventMessages.execution(fill.envelope, fill.envelope.payload as BrokerExecutionPayload, InstrumentNames.NONE)!!.text)
        val order = reader.read(ContractExamples.event("trade.order.filled", 1), "trade.order-event")
        val rejected = (order.envelope.payload as TradeOrderPayload).copy(status = "REJECTED", rejectCode = "MARKET_CLOSED", exchangeCode = null)
        assertEquals("삼성전자(005930) 매수 주문 거부: 정규장 시간이 아님", EventMessages.order(order.envelope, rejected, samsung)!!.text)
    }

    private class FakeInstrument : InternalClient {
        var calls = 0
        var answer: () -> Any = { InstrumentNameClient.Detail("삼성전자") }
        override val target = "instrument-server"
        override fun <T : Any> get(path: String, query: Map<String, String?>, type: Class<T>): T {
            calls++
            @Suppress("UNCHECKED_CAST") return answer() as T
        }
        override fun <T : Any> post(path: String, body: Any, type: Class<T>): T = error("no posts")
    }

    private class Ticking(var now: Instant) : Clock() {
        override fun getZone() = ZoneOffset.UTC
        override fun withZone(zone: java.time.ZoneId?) = this
        override fun instant() = now
    }

    @Test
    fun `names are cached, a failure keeps the last name, unsafe codes are never sent`() {
        val fake = FakeInstrument()
        val clock = Ticking(Instant.parse("2026-12-10T00:00:00Z"))
        val names = InstrumentNameClient(fake, clock)
        assertEquals("삼성전자", names.name("KRX", "005930"))
        assertEquals("삼성전자", names.name("KRX", "005930"))
        assertEquals(1, fake.calls)
        // Seven hours later the entry is old; instrument is down → the old name is still used.
        clock.now = clock.now.plusSeconds(7 * 3600)
        fake.answer = { throw InternalCallFailure(InternalFailureKind.UNKNOWN, "instrument-server") }
        assertEquals("삼성전자", names.name("KRX", "005930"))
        // Unknown instrument → null (code only), and nothing is asked for a path-unsafe code.
        fake.answer = { throw InternalCallFailure(InternalFailureKind.REJECTED, "instrument-server", 404) }
        assertNull(names.name("KRX", "999999"))
        val before = fake.calls
        assertNull(names.name("KRX", "../admin"))
        assertEquals(before, fake.calls)
    }
}
