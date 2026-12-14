package com.pass.risk

import com.pass.contracts.ContractExamples
import org.apache.kafka.clients.consumer.ConsumerRecord
import com.pass.contracts.event.TradeLastFill
import com.pass.contracts.event.TradeOrderPayload
import com.pass.contracts.redis.MarketQuoteFields as F
import com.pass.core.UuidV7
import com.pass.risk.application.ReservationService
import com.pass.risk.application.port.ConsumedEvent
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.data.redis.core.StringRedisTemplate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** 05 12장 on real MySQL and Redis: limits under concurrency, environment gate, kill switch, replay, reservations. */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.risk.require-regular-session=false",
    "pass.risk.default-limits.DOMESTIC.max-daily-order-count=3", "spring.data.redis.username=", "spring.data.redis.password=",
    "spring.datasource.hikari.maximum-pool-size=12", "pass.risk.strategy-limits.max-daily-order-count=2",
])
class RiskCheckIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 9 }

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("risk")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
            registry.add("pass.internal-api.targets.instrument-server.base-url") { FakeInstrument.baseUrl }
            registry.add("pass.internal-api.targets.account-server.base-url") { FakeAccount.baseUrl }
        }
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var redisTemplate: StringRedisTemplate
    @Autowired lateinit var reservations: ReservationService
    @Autowired lateinit var listener: com.pass.risk.infrastructure.kafka.TradeOrderEventListener
    private val api = SignedApi({ port }, secret)

    private fun id() = UuidV7.next().toString()
    private fun quote(symbol: String, state: String = "LIVE", verified: Instant = Instant.now()) =
        redisTemplate.opsForHash<String, String>().putAll("market:quote:DOMESTIC:$symbol", mapOf(F.PRICE to "70000", F.CURRENCY to "KRW",
            F.STATE to state, F.VERIFIED_AT to verified.toString(), F.VISIBILITY to "OWNER_ONLY"))
    private fun order(user: String, account: String, orderId: String = id(), environment: String = "kr-virtual", symbol: String = "005930",
                      price: String? = "70000", side: String = "BUY") = linkedMapOf(
        "orderId" to orderId, "clientOrderId" to "c-$orderId", "kind" to "NEW", "userId" to user, "accountId" to account,
        "environment" to environment, "market" to "DOMESTIC", "exchange" to "KRX", "symbol" to symbol, "side" to side,
        "orderType" to if (price == null) "MARKET" else "LIMIT", "quantity" to "10", "price" to price, "currency" to "KRW", "source" to "manual")
    private fun check(user: String, body: Map<String, Any?>, caller: String = "trade-server") =
        api.call("POST", "/internal/v1/risk/checks", user, body, caller)

    @BeforeEach
    fun quotes() { quote("005930") }

    @Test
    fun `an approved order reserves once, and the same order ID gets the stored answer`() {
        val user = id(); val account = id(); val body = order(user, account)
        val first = check(user, body)
        assertThat(first.status).isEqualTo(200)
        assertThat(first.json["decision"].asString()).isEqualTo("APPROVED")
        assertThat(first.json["reservedAmountKrw"].asString()).isEqualTo("700000.0000")
        val again = check(user, body)
        assertThat(again.json["checkId"].asString()).isEqualTo(first.json["checkId"].asString())
        assertThat(again.json["replayed"].asBoolean()).isTrue()
        assertThat(jdbc.queryForObject("SELECT order_count FROM daily_usage WHERE account_id = ?", Int::class.java, account)).isEqualTo(1)
        // Market buy: last price + 5% buffer.
        assertThat(check(user, order(user, account, price = null)).json["reservedAmountKrw"].asString()).isEqualTo("735000.0000")
    }

    @Test
    fun `ten checks at once on one account pass exactly the daily count of three`() {
        val user = id(); val account = id()
        val pool = Executors.newFixedThreadPool(10)
        val answers = pool.invokeAll((1..10).map { Callable { check(user, order(user, account)) } }).map { it.get() }
        pool.shutdown()
        assertThat(answers.map { it.status }).containsOnly(200)
        assertThat(answers.count { it.json["decision"].asString() == "APPROVED" }).isEqualTo(3)
        assertThat(answers.filter { it.json["decision"].asString() == "REJECTED" }.map { it.json["rejectCode"].asString() })
            .containsOnly("DAILY_COUNT_EXCEEDED")
        assertThat(jdbc.queryForObject("SELECT reserved_amount_krw FROM daily_usage WHERE account_id = ?", BigDecimal::class.java, account))
            .isEqualByComparingTo("2100000")
    }

    @Test
    fun `a strategy stops at its own daily count while the account goes on, and source must name one strategy`() {
        val user = id(); val account = id(); val strategy = "strategy:${id()}"
        // T-2 (사용자 결정 2026-12-13): a strategy's one order is at most half the account's — 10주 × 70,000 = 700,000원 > 500,000원.
        assertThat(check(user, order(user, account) + ("source" to strategy)).json["rejectCode"].asString()).isEqualTo("STRATEGY_ORDER_AMOUNT_EXCEEDED")
        val answers = (1..3).map { check(user, order(user, account) + ("source" to strategy) + ("quantity" to "5")).json }
        assertThat(answers.map { it["decision"].asString() }).containsExactly("APPROVED", "APPROVED", "REJECTED")
        assertThat(answers[2]["rejectCode"].asString()).isEqualTo("STRATEGY_DAILY_COUNT_EXCEEDED")
        assertThat(answers[2]["message"].asString()).contains("전략")
        // The account's own count (3) is not used up by the refusal: a manual order still passes.
        assertThat(check(user, order(user, account)).json["decision"].asString()).isEqualTo("APPROVED")
        assertThat(jdbc.queryForObject("SELECT order_count FROM daily_usage WHERE account_id = ? AND scope = ?", Int::class.java,
            account, "STRATEGY:${strategy.removePrefix("strategy:")}")).isEqualTo(2)
        assertThat(check(user, order(user, id()) + ("source" to "strategy:my-name")).status).isEqualTo(400)
    }

    @Test
    fun `broker paper and live environments, other callers and other users are refused`() {
        val user = id(); val account = id()
        listOf("kr-demo", "kr-live").forEach {
            val answer = check(user, order(user, account, environment = it))
            assertThat(answer.json["rejectCode"].asString()).isEqualTo("LIVE_ENV_FORBIDDEN")
        }
        assertThat(check(user, order(user, account), caller = "account-server").status).isEqualTo(403)
        assertThat(check(id(), order(user, account)).status).isEqualTo(400)
    }

    @Test
    fun `no quote, a stale quote and a far price are refused without reserving`() {
        val user = id(); val account = id()
        assertThat(check(user, order(user, account, symbol = "000660")).json["rejectCode"].asString()).isEqualTo("QUOTE_UNAVAILABLE")
        quote("035420", state = "STALE")
        assertThat(check(user, order(user, account, symbol = "035420")).json["rejectCode"].asString()).isEqualTo("QUOTE_STALE")
        quote("035720", verified = Instant.now().minusSeconds(30))
        assertThat(check(user, order(user, account, symbol = "035720")).json["rejectCode"].asString()).isEqualTo("QUOTE_STALE")
        val far = check(user, order(user, account, price = "80000"))
        assertThat(far.json["rejectCode"].asString()).isEqualTo("PRICE_TOO_FAR")
        assertThat(far.json["message"].asString()).doesNotContain("70000")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM limit_reservation WHERE account_id = ?", Int::class.java, account)).isZero()
        // E-2: decisions are kept as they were made.
        org.assertj.core.api.Assertions.assertThatThrownBy { jdbc.update("UPDATE risk_check SET decision = 'APPROVED' WHERE user_id = ?", user) }
            .hasMessageContaining("insert-only")
    }

    @Test
    fun `unknown and halted instruments, off-tick prices and a repeated order are refused (3, 5, 13)`() {
        val user = id(); val account = id()
        quote("999999"); quote("000270")
        assertThat(check(user, order(user, account, symbol = "999999")).json["rejectCode"].asString()).isEqualTo("INSTRUMENT_UNKNOWN")
        assertThat(check(user, order(user, account, symbol = "000270")).json["rejectCode"].asString()).isEqualTo("INSTRUMENT_HALTED")
        // KRX 50,000~200,000 moves by 100 (the example's bands): 70,050 is off the tick.
        assertThat(check(user, order(user, account, price = "70050")).json["rejectCode"].asString()).isEqualTo("TICK_SIZE_INVALID")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM limit_reservation WHERE account_id = ?", Int::class.java, account)).isZero()
        // 13번: five identical market orders pass (this user's daily count raised to 20), the sixth is refused.
        jdbc.update("INSERT INTO risk_limit (id, scope, limit_key, limit_value, enabled, version, created_at, updated_at) " +
            "VALUES (?, ?, 'max_daily_order_count', 20, TRUE, 0, UTC_TIMESTAMP(6), UTC_TIMESTAMP(6))", id(), "USER:$user")
        val answers = (1..6).map { check(user, order(user, account, price = null)).json }
        assertThat(answers.take(5).map { it["decision"].asString() }).containsOnly("APPROVED")
        assertThat(answers.last()["rejectCode"].asString()).isEqualTo("ABNORMAL_REPEAT")
        assertThat(check(user, order(user, account, price = null, side = "SELL")).json["decision"].asString()).isEqualTo("APPROVED")
    }

    @Test
    fun `the kill switch stops every new order until it is released at the version that was read`() {
        val user = id(); val account = id()
        val on = api.call("POST", "/internal/v1/admin/risk/kill-switch/on", null, mapOf("reason" to "점검"), caller = "admin-server")
        assertThat(on.json["on"].asBoolean()).isTrue()
        assertThat(check(user, order(user, account)).json["rejectCode"].asString()).isEqualTo("KILL_SWITCH_ON")
        assertThat(api.call("POST", "/internal/v1/admin/risk/kill-switch/on", null, mapOf("reason" to "x"), caller = "trade-server").status)
            .isEqualTo(403)
        val version = on.json["version"].asLong()
        assertThat(api.call("POST", "/internal/v1/admin/risk/kill-switch/release", null,
            mapOf("reason" to "끝", "expectedVersion" to version - 1), caller = "admin-server").status).isEqualTo(409)
        assertThat(api.call("POST", "/internal/v1/admin/risk/kill-switch/release", null,
            mapOf("reason" to "끝", "expectedVersion" to version), caller = "admin-server").json["on"].asBoolean()).isFalse()
        assertThat(jdbc.queryForList("SELECT topic FROM outbox", String::class.java)).contains("risk.kill-switch", "risk.alert")
        assertThat(check(user, order(user, account)).json["decision"].asString()).isEqualTo("APPROVED")
    }

    @Test
    fun `an operator's user limit applies to the next check, leaves insert-only history and can be turned off (12단계)`() {
        val user = id(); val account = id(); val operator = id()
        val path = "/internal/v1/admin/risk/limits"
        val change = mapOf("scope" to "USER:$user", "limitKey" to "max_order_amount", "value" to "500000", "reason" to "시험")
        assertThat(api.call("PUT", path, operator, change, caller = "trade-server").status).isEqualTo(403)
        assertThat(api.call("PUT", path, operator, change + ("limitKey" to "no_such_key"), caller = "admin-server").json["code"].asString())
            .isEqualTo("LIMIT_KEY_UNKNOWN")
        assertThat(api.call("PUT", path, operator, change + ("limitKey" to "max_daily_order_count") + ("value" to "1.5"), caller = "admin-server")
            .json["code"].asString()).isEqualTo("LIMIT_VALUE_INVALID")
        val first = api.call("PUT", path, operator, change, caller = "admin-server")
        assertThat(first.status).isEqualTo(200)
        assertThat(first.json["after"].asString()).isEqualTo("500000")
        assertThat(check(user, order(user, account)).json["rejectCode"].asString()).isEqualTo("ORDER_AMOUNT_EXCEEDED")
        val table = api.call("GET", path, operator, caller = "admin-server")
        assertThat(table.json["overrides"].any { it["scope"].asString() == "USER:$user" && it["enabled"].asBoolean() }).isTrue()
        assertThat(table.json["defaults"]["DOMESTIC"]["maxOrderAmountKrw"].asString()).isEqualTo("1000000")
        val off = api.call("PUT", path, operator, change + ("value" to null), caller = "admin-server")
        assertThat(off.json["before"].asString()).isEqualTo("500000")
        assertThat(check(user, order(user, account)).json["decision"].asString()).isEqualTo("APPROVED")
        assertThat(jdbc.queryForList("SELECT changed_by FROM risk_limit_history WHERE scope = ?", String::class.java, "USER:$user"))
            .containsExactly(operator, operator)
        assertThatThrownBy { jdbc.update("UPDATE risk_limit_history SET reason = 'x' WHERE scope = ?", "USER:$user") }
            .hasMessageContaining("insert-only")
    }

    @Test
    fun `the shared trade order filled example confirms the reservation (receiving side, E-3)`() {
        val user = "01a2a0e0-0000-7000-8000-0000000000b1"; val account = id(); val orderId = id()
        assertThat(check(user, order(user, account, orderId)).json["decision"].asString()).isEqualTo("APPROVED")
        val event = ContractExamples.event("trade.order.filled", 1).replace("01a2a0e1-0000-7000-8000-000000000001", orderId)
            .replace("01a2a0e0-0000-7000-8000-00000000a001", account).replace("01a2a0e3-5c1d-7a10-8a3b-1c2d3e4f5a6b", id())
        listener.consume(ConsumerRecord("trade.order-event", 0, 0L, orderId, event))
        assertThat(jdbc.queryForObject("SELECT status FROM limit_reservation WHERE order_id = ?", String::class.java, orderId)).isEqualTo("CONFIRMED")
        assertThat(jdbc.queryForObject("SELECT filled_amount_krw FROM daily_usage WHERE account_id = ?", BigDecimal::class.java, account))
            .isEqualByComparingTo("700000")
    }

    @Test
    fun `order events release or confirm the reservation once, older versions do nothing`() {
        val user = id(); val account = id(); val orderId = id()
        check(user, order(user, account, orderId))
        fun event(type: String, version: Long, payload: TradeOrderPayload) = reservations.apply("g",
            ConsumedEvent(id(), "trade.order.$type", "trade.order-event", 0, version, orderId, version), payload)
        val base = TradeOrderPayload(orderId, "c", "NEW", null, user, account, "DOMESTIC", "VIRTUAL", "005930", "KRX", "BUY", "LIMIT",
            BigDecimal.TEN, BigDecimal("70000"), "KRW", "ACCEPTED", "FILLED", "EXECUTION", orderId, BigDecimal.TEN, BigDecimal("69000"),
            BigDecimal.ZERO, TradeLastFill("$orderId:1", BigDecimal.TEN, BigDecimal("69000"), Instant.now()), null, null, null, "manual", null)
        event("filled", 4, base)
        event("filled", 4, base)
        event("rejected", 3, base.copy(status = "REJECTED", rejectKind = "NOT_SENT"))
        val row = jdbc.queryForMap("SELECT order_count, reserved_amount_krw, filled_amount_krw FROM daily_usage WHERE account_id = ?", account)
        assertThat(row["order_count"]).isEqualTo(1)
        assertThat(row["reserved_amount_krw"] as BigDecimal).isEqualByComparingTo("0")
        assertThat(row["filled_amount_krw"] as BigDecimal).isEqualByComparingTo("690000")
        val other = id()
        check(user, order(user, account, other))
        reservations.apply("g", ConsumedEvent(id(), "trade.order.rejected", "trade.order-event", 0, 9, other, 3),
            base.copy(orderId = other, status = "REJECTED", rejectKind = "NOT_SENT", lastFill = null))
        assertThat(jdbc.queryForObject("SELECT order_count FROM daily_usage WHERE account_id = ?", Int::class.java, account)).isEqualTo(1)
    }

    @Test
    fun `buys stop at the day's loss, the weight of one symbol and a missing account snapshot, while sells go on (11, 12)`() {
        val user = id()
        fun buy(account: String) = check(user, order(user, account)).json["rejectCode"]
        val losing = id(); FakeAccount.answer(losing, total = "10000000", dailyPnl = "-300000", held005930 = "0")
        assertThat(buy(losing).asString()).isEqualTo("DAILY_LOSS_REACHED")
        assertThat(check(user, order(user, losing, side = "SELL")).json["decision"].asString()).isEqualTo("APPROVED")
        // 2,500,000 held + 700,000 = 32% of 10,000,000 (> 30%).
        val heavy = id(); FakeAccount.answer(heavy, total = "10000000", dailyPnl = "0", held005930 = "2500000")
        assertThat(buy(heavy).asString()).isEqualTo("CONCENTRATION_EXCEEDED")
        // 1,500,000 held: the first buy (22%) passes; the snapshot does not show it yet, but its reservation counts (29%), the third does not.
        val growing = id(); FakeAccount.answer(growing, total = "10000000", dailyPnl = "0", held005930 = "1500000")
        assertThat(buy(growing).isNull).isTrue()
        assertThat(buy(growing).isNull).isTrue()
        assertThat(buy(growing).asString()).isEqualTo("CONCENTRATION_EXCEEDED")
        // Filled (CONFIRMED) after the snapshot still counts: the snapshot does not hold them yet (UTC times, found in the real run).
        jdbc.update("UPDATE limit_reservation SET status = 'CONFIRMED' WHERE account_id = ?", growing)
        assertThat(buy(growing).asString()).isEqualTo("CONCENTRATION_EXCEEDED")
        val unknown = id(); FakeAccount.down(unknown)
        assertThat(buy(unknown).asString()).isEqualTo("SNAPSHOT_STALE")
        assertThat(check(user, order(user, unknown, side = "SELL")).json["decision"].asString()).isEqualTo("APPROVED")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM account_snapshot WHERE account_id = ?", Int::class.java, heavy)).isEqualTo(1)
    }
}
