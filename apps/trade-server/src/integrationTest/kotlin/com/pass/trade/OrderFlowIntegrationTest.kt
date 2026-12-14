package com.pass.trade

import com.pass.contracts.ContractExamples
import org.apache.kafka.clients.consumer.ConsumerRecord
import com.pass.contracts.event.BrokerExecutionPayload
import com.pass.contracts.event.ExecutionNotice
import com.pass.core.UuidV7
import com.pass.trade.application.ExecutionApplier
import com.pass.trade.application.RecoveryService
import com.pass.trade.application.port.AccountDirectory
import com.pass.trade.application.port.BrokerAnswer
import com.pass.trade.application.port.BrokerGateway
import com.pass.trade.application.port.ConsumedEvent
import com.pass.trade.application.port.InstrumentTypes
import com.pass.trade.application.port.OwnedAccount
import com.pass.trade.application.port.RiskAnswer
import com.pass.trade.application.port.RiskGateway
import com.pass.trade.domain.TradeOrder
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** Test doubles for risk and broker-virtual: scripted answers per symbol, and a count of what was sent. */
class Doubles : RiskGateway, BrokerGateway, AccountDirectory, InstrumentTypes {
    val sent = ConcurrentHashMap<String, AtomicInteger>()
    val placeAnswers = ConcurrentHashMap<String, BrokerAnswer>()
    val storedAnswers = ConcurrentHashMap<String, BrokerAnswer>()
    val accounts = ConcurrentHashMap<String, List<OwnedAccount>>()
    override fun check(order: TradeOrder) = if (order.symbol == "000660") RiskAnswer.Rejected("DAILY_COUNT_EXCEEDED", "x") else RiskAnswer.Approved
    override fun place(order: TradeOrder, attempt: Int): BrokerAnswer {
        sent.computeIfAbsent(order.id) { AtomicInteger() }.incrementAndGet()
        Thread.sleep(50)
        return placeAnswers[order.symbol] ?: BrokerAnswer.Accepted(order.id)
    }
    override fun cancel(order: TradeOrder) = BrokerAnswer.Accepted(order.id)
    override fun stored(order: TradeOrder, attempt: Int) = storedAnswers[order.id] ?: BrokerAnswer.Absent
    override fun accountsOf(userId: String) = accounts[userId].orEmpty()
    /** B5: instrument answers ETF for 069500, nothing for 999999 (lookup failed), STOCK otherwise. */
    override fun typeOf(exchange: String, symbol: String) = when (symbol) { "069500" -> "ETF"; "999999" -> null; else -> "STOCK" }
}

/** 05 12장 on real MySQL: double click, UNKNOWN never re-sent, restart recovery, fills before accept, environment gate. */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.trade.recovery.enabled=false",
    "spring.datasource.hikari.maximum-pool-size=25",
])
class OrderFlowIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 5 }
        val doubles = Doubles()

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("trade")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
        }
    }

    @TestConfiguration
    class Wiring {
        /** One bean: it is the risk gateway, the broker gateway and the account directory at once. */
        @Bean @Primary fun doublesBean(): Doubles = doubles
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var recovery: RecoveryService
    @Autowired lateinit var applier: ExecutionApplier
    @Autowired lateinit var listener: com.pass.trade.infrastructure.kafka.ExecutionListener
    private val mapper = tools.jackson.databind.json.JsonMapper.builder().build()
    @Autowired lateinit var meters: io.micrometer.core.instrument.MeterRegistry
    private val api = SignedApi({ port }, secret)

    private fun id() = UuidV7.next().toString()
    private fun user(): Pair<String, String> = id().let { u -> id().also { doubles.accounts[u] = listOf(OwnedAccount(it, "kr-virtual")) }.let { u to it } }
    private fun body(account: String, client: String = "c-${id()}", symbol: String = "005930", environment: String = "kr-virtual") = mapOf(
        "clientOrderId" to client, "accountId" to account, "environment" to environment, "symbol" to symbol, "side" to "BUY",
        "orderType" to "LIMIT", "quantity" to "10", "price" to "70000", "currency" to "KRW")
    private fun place(user: String, body: Map<String, Any?>) = api.call("POST", "/api/v1/orders", user, body, caller = "gateway")
    private fun events(orderId: String) = jdbc.queryForList("SELECT type FROM outbox WHERE aggregate_id = ? ORDER BY created_at, id", String::class.java, orderId)

    @Test
    fun `twenty clicks with one clientOrderId make one order and one broker call`() {
        val (user, account) = user()
        val body = body(account)
        val pool = Executors.newFixedThreadPool(20)
        val answers = pool.invokeAll((1..20).map { Callable { place(user, body) } }).map { it.get() }
        pool.shutdown()
        val orderIds = answers.map { it.json["orderId"].asString() }.toSet()
        assertThat(orderIds).hasSize(1)
        assertThat(answers.count { it.status == 201 }).isEqualTo(1)
        assertThat(answers.filter { it.status == 200 }.all { it.json["replayed"].asBoolean() }).isTrue()
        assertThat(doubles.sent[orderIds.single()]!!.get()).isEqualTo(1)
        assertThat(place(user, body + ("quantity" to "11")).status).isEqualTo(409)
        assertThat(events(orderIds.single())).containsExactly("trade.order.created", "trade.order.sending", "trade.order.accepted")
        // B5: the type read once at creation is kept with the order (and sent to broker-virtual with every attempt).
        assertThat(jdbc.queryForObject("SELECT instrument_type FROM orders WHERE id = ?", String::class.java, orderIds.single())).isEqualTo("STOCK")
        val etf = place(user, body(account, symbol = "069500")).json["orderId"].asString()
        assertThat(jdbc.queryForObject("SELECT instrument_type FROM orders WHERE id = ?", String::class.java, etf)).isEqualTo("ETF")
        val unknown = place(user, body(account, symbol = "999999"))
        assertThat(unknown.status).isEqualTo(201)
        assertThat(jdbc.queryForObject("SELECT instrument_type FROM orders WHERE id = ?", String::class.java, unknown.json["orderId"].asString())).isNull()
    }

    @Test
    fun `the strategy entry takes only strategy-server, the owner's signature and a strategy source`() {
        val (user, account) = user()
        val source = "strategy:${id()}"
        val order = body(account, client = "co-${id()}") + mapOf("exchangeCode" to "KRX", "amount" to null, "source" to source)
        fun internal(who: String?, payload: Map<String, Any?>, caller: String = "strategy-server") =
            api.call("POST", "/internal/v1/orders", who, payload, caller = caller)
        assertThat(internal(user, order, caller = "gateway").status).isEqualTo(403)
        assertThat(internal(user, order + ("source" to "manual")).status).isEqualTo(400)
        assertThat(internal(user, order + ("environment" to "kr-demo")).status).isEqualTo(403)
        // Somebody else's signature cannot use this user's account.
        assertThat(internal(id(), order).status).isEqualTo(404)
        val first = internal(user, order)
        assertThat(first.status).isEqualTo(201)
        assertThat(first.json["status"].asString()).isEqualTo("ACCEPTED")
        val again = internal(user, order)
        assertThat(again.status).isEqualTo(200)
        assertThat(again.json["replayed"].asBoolean()).isTrue()
        val orderId = first.json["orderId"].asString()
        assertThat(jdbc.queryForObject("SELECT source FROM orders WHERE id = ?", String::class.java, orderId)).isEqualTo(source)
        assertThat(doubles.sent[orderId]!!.get()).isEqualTo(1)
    }

    @Test
    fun `broker paper or live environments, other users' accounts and risk refusals never reach the broker`() {
        val (user, account) = user()
        assertThat(place(user, body(account, environment = "kr-demo")).status).isEqualTo(403)
        assertThat(place(user, body(account, environment = "kr-live")).status).isEqualTo(403)
        assertThat(place(id(), body(account)).status).isEqualTo(404)
        val refused = place(user, body(account, symbol = "000660"))
        assertThat(refused.status).isEqualTo(201)
        assertThat(refused.json["status"].asString()).isEqualTo("REJECTED")
        assertThat(refused.json["rejectCode"].asString()).isEqualTo("DAILY_COUNT_EXCEEDED")
        assertThat(doubles.sent[refused.json["orderId"].asString()]).isNull()
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM orders WHERE user_id = ?", Int::class.java, user)).isEqualTo(1)
    }

    @Test
    fun `an UNKNOWN order is confirmed by asking, never sent again`() {
        val (user, account) = user()
        doubles.placeAnswers["035420"] = BrokerAnswer.Unknown
        val answer = place(user, body(account, symbol = "035420"))
        val orderId = answer.json["orderId"].asString()
        assertThat(answer.json["status"].asString()).isEqualTo("UNKNOWN")
        recovery.confirmUnknown()
        assertThat(status(orderId)).isEqualTo("UNKNOWN")
        doubles.storedAnswers[orderId] = BrokerAnswer.Accepted(orderId)
        recovery.confirmUnknown()
        assertThat(status(orderId)).isEqualTo("ACCEPTED")
        assertThat(doubles.sent[orderId]!!.get()).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT ever_unknown FROM orders WHERE id = ?", Boolean::class.java, orderId)).isTrue()
    }

    @Test
    fun `operators list UNKNOWN orders and ask again for one, which only queries (12단계)`() {
        val (user, account) = user()
        doubles.placeAnswers["051910"] = BrokerAnswer.Unknown
        val orderId = place(user, body(account, symbol = "051910")).json["orderId"].asString()
        doubles.storedAnswers[orderId] = BrokerAnswer.Unknown
        val operator = UuidV7.next().toString()
        assertThat(api.call("GET", "/internal/v1/admin/orders/unknown", operator, caller = "gateway").status).isEqualTo(403)
        val list = api.call("GET", "/internal/v1/admin/orders/unknown", operator, caller = "admin-server")
        assertThat(list.json["orders"].any { it["orderId"].asString() == orderId && it["symbol"].asString() == "051910" }).isTrue()
        val still = api.call("POST", "/internal/v1/admin/orders/$orderId/recheck", operator, emptyMap<String, Any>(), caller = "admin-server")
        assertThat(still.json["resolved"].asBoolean()).isFalse()
        doubles.storedAnswers[orderId] = BrokerAnswer.Accepted(orderId)
        val done = api.call("POST", "/internal/v1/admin/orders/$orderId/recheck", operator, emptyMap<String, Any>(), caller = "admin-server")
        assertThat(done.json["status"].asString()).isEqualTo("ACCEPTED")
        assertThat(doubles.sent[orderId]!!.get()).isEqualTo(1)
        assertThat(api.call("POST", "/internal/v1/admin/orders/${UuidV7.next()}/recheck", operator, emptyMap<String, Any>(), caller = "admin-server")
            .status).isEqualTo(404)
    }

    @Test
    fun `an order UNKNOWN for 30 minutes is flagged for a person once and counted, still never sent again`() {
        val (user, account) = user()
        doubles.placeAnswers["005380"] = BrokerAnswer.Unknown
        val orderId = place(user, body(account, symbol = "005380")).json["orderId"].asString()
        doubles.storedAnswers[orderId] = BrokerAnswer.Unknown
        recovery.confirmUnknown()
        val before = recovery.overdueUnknown.get()
        jdbc.update("UPDATE orders SET updated_at = DATE_SUB(UTC_TIMESTAMP(6), INTERVAL 31 MINUTE) WHERE id = ?", orderId)
        recovery.confirmUnknown()
        assertThat(recovery.overdueUnknown.get()).isEqualTo(before + 1)
        assertThat(meters.get("pass.trade.orders.unknown.overdue").gauge().value()).isEqualTo((before + 1).toDouble())
        assertThat(status(orderId)).isEqualTo("UNKNOWN")
        assertThat(doubles.sent[orderId]!!.get()).isEqualTo(1)
        doubles.storedAnswers[orderId] = BrokerAnswer.Accepted(orderId)
        recovery.confirmUnknown()
        assertThat(status(orderId)).isEqualTo("ACCEPTED")
        assertThat(recovery.overdueUnknown.get()).isEqualTo(before)
    }

    @Test
    fun `after a restart SENDING becomes UNKNOWN and CREATED is abandoned, nothing is sent`() {
        val (user, account) = user()
        val sending = place(user, body(account)).json["orderId"].asString()
        val created = place(user, body(account)).json["orderId"].asString()
        jdbc.update("UPDATE orders SET status = 'SENDING' WHERE id = ?", sending)
        jdbc.update("UPDATE orders SET status = 'CREATED' WHERE id = ?", created)
        val before = doubles.sent.values.sumOf { it.get() }
        recovery.recover(startup = true)
        assertThat(status(sending)).isEqualTo("UNKNOWN")
        assertThat(status(created)).isEqualTo("REJECTED")
        assertThat(jdbc.queryForObject("SELECT reject_kind FROM orders WHERE id = ?", String::class.java, created)).isEqualTo("ABANDONED")
        assertThat(doubles.sent.values.sumOf { it.get() }).isEqualTo(before)
    }

    @Test
    fun `a fill that arrives before the accept answer fills the order once, a fill on a closed order asks for a person`() {
        val (user, account) = user()
        val orderId = place(user, body(account)).json["orderId"].asString()
        jdbc.update("UPDATE orders SET status = 'SENDING' WHERE id = ?", orderId)
        fun fill(no: String, qty: String, cum: String, eventId: String = id()) = applier.apply("g",
            ConsumedEvent(eventId, "broker.execution.fill", "broker.execution", 0, 1, orderId, 2),
            BrokerExecutionPayload("VIRTUAL", account, "DOMESTIC", "KRX", orderId, "c", orderId, "OURS", ExecutionNotice.FILL, "$orderId:$no",
                "005930", "BUY", BigDecimal.TEN, BigDecimal(qty), BigDecimal("70000"), BigDecimal(cum), "KRW", Instant.now(), Instant.now(), "VIRTUAL"))
        fill("1", "10", "10")
        fill("1", "10", "10")
        assertThat(status(orderId)).isEqualTo("FILLED")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM order_fill WHERE order_id = ?", Int::class.java, orderId)).isEqualTo(1)
        fill("2", "1", "11")
        assertThat(status(orderId)).isEqualTo("FILLED")
        assertThat(events(orderId)).contains("trade.order.filled", "trade.order.attention-required")
        val versions = jdbc.queryForList("SELECT version FROM order_event WHERE order_id = ? ORDER BY version", Long::class.java, orderId)
        assertThat(versions).isEqualTo((1L..versions.size).toList())
    }

    @Test
    fun `the shared broker execution example fills an order and the order event has the fields of the shared example (E-3)`() {
        val (user, account) = user()
        val orderId = place(user, body(account)).json["orderId"].asString()
        val fill = ContractExamples.event("broker.execution.fill", 1).replace("01a2a0e1-0000-7000-8000-000000000001", orderId)
            .replace("01a2a0e0-0000-7000-8000-00000000a001", account).replace("01a2a0e2-5c1d-7a10-8a3b-1c2d3e4f5a6b", id())
        listener.consume(ConsumerRecord("broker.execution", 0, 0L, orderId, fill))
        assertThat(status(orderId)).isEqualTo("FILLED")
        val sent = mapper.readTree(jdbc.queryForObject("SELECT payload FROM outbox WHERE aggregate_id = ? AND type = 'trade.order.filled'",
            String::class.java, orderId))
        val example = mapper.readTree(ContractExamples.event("trade.order.filled", 1))
        assertThat(fields(sent)).isEqualTo(fields(example))
        assertThat(sent["payload"]["userId"].asString()).isEqualTo(user)
        assertThat(sent["payload"]["cause"].asString()).isEqualTo("EXECUTION")
        // E-2: the order history cannot be rewritten or erased, even by the server's own account.
        org.assertj.core.api.Assertions.assertThatThrownBy { jdbc.update("UPDATE order_event SET cause = 'MANUAL' WHERE order_id = ?", orderId) }
            .hasMessageContaining("insert-only")
        org.assertj.core.api.Assertions.assertThatThrownBy { jdbc.update("DELETE FROM order_event WHERE order_id = ?", orderId) }
            .hasMessageContaining("insert-only")
    }

    private fun fields(node: tools.jackson.databind.JsonNode, prefix: String = ""): Set<String> = node.properties().flatMap { (key, value) ->
        if (value.isObject) fields(value, "$prefix$key.") + "$prefix$key" else setOf("$prefix$key")
    }.toSet()

    @Test
    fun `cancel works on an accepted order of the owner only`() {
        val (user, account) = user()
        val orderId = place(user, body(account)).json["orderId"].asString()
        assertThat(api.call("POST", "/api/v1/orders/$orderId/cancel", id(), null, caller = "gateway").status).isEqualTo(404)
        val canceled = api.call("POST", "/api/v1/orders/$orderId/cancel", user, null, caller = "gateway")
        assertThat(canceled.json["status"].asString()).isEqualTo("CANCELED")
        assertThat(api.call("POST", "/api/v1/orders/$orderId/cancel", user, null, caller = "gateway").status).isEqualTo(409)
        assertThat(api.call("POST", "/api/v1/orders", user, body(account), caller = "account-server").status).isEqualTo(403)
    }

    @Test
    fun `operators search orders by member and page by cursor, see events and fills, and never another member's order (02 6_3_1)`() {
        val (user, account) = user()
        val (other, otherAccount) = user()
        val first = place(user, body(account)).json["orderId"].asString()
        val second = place(user, body(account, symbol = "000660")).json["orderId"].asString()
        val theirs = place(other, body(otherAccount)).json["orderId"].asString()
        val operator = UuidV7.next().toString()
        fun admin(path: String) = api.call("GET", path, operator, caller = "admin-server")

        val page = admin("/internal/v1/admin/orders?userId=$user&limit=1")
        assertThat(page.status).isEqualTo(200)
        assertThat(each(page.json["orders"]) { it["order"]["orderId"].asString() }).containsExactly(second)
        assertThat(page.json["orders"][0]["userId"].asString()).isEqualTo(user)
        val rest = admin("/internal/v1/admin/orders?userId=$user&limit=1&cursor=${page.json["nextCursor"].asString()}")
        assertThat(each(rest.json["orders"]) { it["order"]["orderId"].asString() }).containsExactly(first)
        assertThat(rest.json["nextCursor"].isNull).isTrue()
        val rejected = admin("/internal/v1/admin/orders?userId=$user&status=REJECTED")
        assertThat(each(rejected.json["orders"]) { it["order"]["rejectCode"].asString() }).containsExactly("DAILY_COUNT_EXCEEDED")

        val detail = admin("/internal/v1/admin/orders/$first?userId=$user")
        assertThat(detail.json["row"]["source"].asString()).isEqualTo("manual")
        assertThat(each(detail.json["events"]) { it["to"].asString() }).containsExactly("CREATED", "SENDING", "ACCEPTED")
        assertThat(detail.json["fills"].size()).isZero()
        // Opened under another member: not found, as if it did not exist.
        assertThat(admin("/internal/v1/admin/orders/$theirs?userId=$user").json["code"].asString()).isEqualTo("ORDER_NOT_FOUND")
        // Without a member or an account the period must be given and short.
        assertThat(admin("/internal/v1/admin/orders?symbol=005930").json["code"].asString()).isEqualTo("PERIOD_REQUIRED")
        val now = Instant.now()
        val recent = admin("/internal/v1/admin/orders?symbol=005930&limit=100&from=${now.minusSeconds(3600)}&to=${now.plusSeconds(60)}")
        assertThat(each(recent.json["orders"]) { it["order"]["orderId"].asString() }).contains(first, theirs).doesNotContain(second)
        assertThat(api.call("GET", "/internal/v1/admin/orders?userId=$user", operator, caller = "gateway").status).isEqualTo(403)
    }

    private fun each(list: tools.jackson.databind.JsonNode, value: (tools.jackson.databind.JsonNode) -> String) = (0 until list.size()).map { value(list[it]) }

    private fun status(orderId: String) = jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String::class.java, orderId)
}
