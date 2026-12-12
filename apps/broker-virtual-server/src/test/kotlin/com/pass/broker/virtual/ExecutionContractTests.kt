package com.pass.broker.virtual

import com.pass.broker.virtual.application.AccountService
import com.pass.broker.virtual.application.FillEngine
import com.pass.broker.virtual.application.port.ConsumedEvent
import com.pass.broker.virtual.domain.OrderTicket
import com.pass.broker.virtual.domain.TradePrice
import com.pass.broker.virtual.domain.VirtualAccount
import com.pass.broker.virtual.domain.VirtualFill
import com.pass.broker.virtual.domain.VirtualOrder
import com.pass.broker.virtual.infrastructure.events.OutboxExecutionEvents
import com.pass.broker.virtual.infrastructure.kafka.AuthUserListener
import com.pass.broker.virtual.infrastructure.kafka.MarketQuoteListener
import com.pass.contracts.ContractExamples
import com.pass.contracts.redis.OwnAccountQuoteUse
import com.pass.core.Currency
import com.pass.core.Market
import com.pass.core.OrderType
import com.pass.core.Side
import com.pass.support.kafka.DeadLetters
import com.pass.support.kafka.EventReader
import com.pass.support.kafka.OutboxWriter
import java.lang.reflect.Proxy
import java.math.BigDecimal
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.kafka.clients.consumer.ConsumerRecord
import org.mockito.ArgumentCaptor
import org.mockito.Mockito.mock
import org.mockito.Mockito.mockingDetails
import org.mockito.Mockito.verify
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.kafka.core.ProducerFactory
import org.springframework.transaction.support.TransactionSynchronizationManager
import tools.jackson.databind.node.ObjectNode
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

/** 01 3.5 계약 (아키텍처 점검 D-7): what broker-virtual sends and reads matches the shared examples. */
class ExecutionContractTests {
    private val mapper = JsonMapper.builder().findAndAddModules().build()
    private val now = Instant.parse("2026-12-09T01:00:01Z")

    /** A JdbcClient that keeps the outbox row's named parameters instead of writing them. */
    private fun recordingJdbc(rows: MutableList<Map<String, Any?>>): JdbcClient {
        val params = linkedMapOf<String, Any?>()
        lateinit var spec: Any
        spec = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(JdbcClient.StatementSpec::class.java)) { _, method, args ->
            when (method.name) {
                "param" -> { if (args.size == 2 && args[0] is String) params[args[0] as String] = args[1]; spec }
                "update" -> { rows += params.toMap(); 1 }
                else -> spec
            }
        }
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(JdbcClient::class.java)) { _, _, _ -> spec } as JdbcClient
    }

    private fun fields(node: JsonNode, prefix: String = ""): Set<String> = node.properties().flatMap { (key, value) ->
        if (value.isObject) fields(value, "$prefix$key.") else setOf("$prefix$key")
    }.toSet()

    @Test
    fun `a fill goes out with exactly the fields of the broker_execution_fill example`() {
        val rows = mutableListOf<Map<String, Any?>>()
        val events = OutboxExecutionEvents(OutboxWriter(recordingJdbc(rows), mapper, "broker-virtual-server"), Clock.fixed(now, ZoneOffset.UTC))
        val account = VirtualAccount("01a2a0e0-0000-7000-8000-00000000a001", "01a2a0e0-0000-7000-8000-0000000000b1", Market.DOMESTIC, Currency.KRW, now)
        val order = VirtualOrder.accept(OrderTicket("01a2a0e1-0000-7000-8000-000000000001", "01a2a0e1-0000-7000-8000-000000000001:1",
            "c1", "h", account.accountId, Side.BUY, OrderType.LIMIT, "005930", "KRX", BigDecimal.TEN, BigDecimal("70000"),
            LocalDate.of(2026, 12, 9), now, null))
        val fill = VirtualFill("f1", order.orderId, 1, BigDecimal.TEN, BigDecimal("70000"), BigDecimal.ZERO, BigDecimal.ZERO, "q1", now)
        TransactionSynchronizationManager.setActualTransactionActive(true)
        try { events.filled(order, account, fill) } finally { TransactionSynchronizationManager.setActualTransactionActive(false) }
        val row = rows.single()
        assertEquals("broker.execution", row["topic"])
        assertEquals(order.orderId, row["aggregateId"])
        val sent = mapper.readTree(row["payload"] as String)
        val example = mapper.readTree(ContractExamples.event("broker.execution.fill", 1))
        assertEquals(fields(example), fields(sent))
        assertEquals("broker.execution.fill", sent["eventType"].asString())
        assertEquals("kr-virtual", sent["environment"].asString())
    }

    @Test
    fun `the market_quote example reaches the fill engine with its visibility`() {
        val engine = mock(FillEngine::class.java)
        val kafka = object : KafkaTemplate<String, String>(ProducerFactory<String, String> { error("unused") }) {}
        val listener = MarketQuoteListener(EventReader(mapper), engine, DeadLetters(kafka, MarketQuoteListener.GROUP),
            OwnAccountQuoteUse.DEFAULTS)
        listener.consume(listOf(ConsumerRecord("market.quote", 0, 0L, "k", ContractExamples.event("market.quote.updated", 1))))
        @Suppress("UNCHECKED_CAST")
        val captor = ArgumentCaptor.forClass(List::class.java) as ArgumentCaptor<List<TradePrice>>
        verify(engine).onTrades(captor.capture() ?: emptyList())
        val example = mapper.readTree(ContractExamples.event("market.quote.updated", 1))["payload"]
        val price = captor.value.single()
        assertEquals(example["symbol"].asString(), price.symbol)
        assertEquals(BigDecimal(example["price"].asString()), price.price)
        assertEquals(example["visibility"].asString() == "SHARED", price.shared)
    }

    @Test
    fun `an OWNER_ONLY price from Toss or an unknown source never reaches fills or balances, KIS does (user decision 2026-12-09)`() {
        val engine = mock(FillEngine::class.java)
        val kafka = object : KafkaTemplate<String, String>(ProducerFactory<String, String> { error("unused") }) {}
        val listener = MarketQuoteListener(EventReader(mapper), engine, DeadLetters(kafka, MarketQuoteListener.GROUP),
            OwnAccountQuoteUse.DEFAULTS)
        fun record(symbol: String, visibility: String, sourceId: String?): ConsumerRecord<String, String?> {
            val tree = mapper.readTree(ContractExamples.event("market.quote.updated", 1)) as ObjectNode
            val payload = tree["payload"] as ObjectNode
            payload.put("symbol", symbol).put("visibility", visibility)
            if (sourceId == null) payload.remove("sourceId") else payload.put("sourceId", sourceId)
            tree.put("eventId", java.util.UUID.randomUUID().toString())
            return ConsumerRecord("market.quote", 0, 0L, "k", mapper.writeValueAsString(tree))
        }
        listener.consume(listOf(record("000001", "OWNER_ONLY", "KIS"), record("000002", "OWNER_ONLY", "TOSS"),
            record("000003", "OWNER_ONLY", "KRX"), record("000004", "OWNER_ONLY", null), record("000005", "SHARED", "TOSS")))
        @Suppress("UNCHECKED_CAST")
        val captor = ArgumentCaptor.forClass(List::class.java) as ArgumentCaptor<List<TradePrice>>
        verify(engine).onTrades(captor.capture() ?: emptyList())
        assertEquals(listOf("000001" to false, "000005" to true), captor.value.map { it.symbol to it.shared }.sortedBy { it.first })
    }

    @Test
    fun `the auth_user_activated example opens accounts for its user`() {
        val accounts = mock(AccountService::class.java)
        AuthUserListener(EventReader(mapper), accounts)
            .consume(ConsumerRecord("auth.user", 0, 5L, "k", ContractExamples.event("auth.user.activated", 1)))
        val example = mapper.readTree(ContractExamples.event("auth.user.activated", 1))
        // Mockito matchers return null, which Kotlin refuses for non-null parameters; read the recorded call instead.
        val call = mockingDetails(accounts).invocations.single()
        assertEquals("onActivated", call.method.name)
        assertEquals(AuthUserListener.GROUP, call.arguments[0])
        assertEquals(example["eventId"].asString(), (call.arguments[1] as ConsumedEvent).eventId)
        assertEquals(example["payload"]["userId"].asString(), call.arguments[2])
    }
}
