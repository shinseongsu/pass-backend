package com.pass.strategy

import com.pass.contracts.internal.trade.StrategyOrderRequest
import com.pass.contracts.internal.trade.StrategyOrderResult
import com.pass.core.Market
import com.pass.core.UuidV7
import com.pass.strategy.application.KillSwitchState
import com.pass.strategy.application.LiveQuote
import com.pass.strategy.application.QuoteEvaluator
import com.pass.strategy.application.RegularBuyRunner
import com.pass.strategy.application.StrategyReadiness
import com.pass.strategy.application.port.MarketLease
import com.pass.strategy.application.port.MarketSessions
import com.pass.strategy.application.port.OrderAnswer
import com.pass.strategy.application.port.StepUpCheck
import com.pass.strategy.application.port.TradeOrders
import com.pass.strategy.application.port.VirtualAccounts
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** Fakes for trade, broker-virtual, auth, market and instrument: scripted answers and what was sent. Never a real server. */
class Fakes : TradeOrders, VirtualAccounts, StepUpCheck, MarketLease, MarketSessions {
    val orders = CopyOnWriteArrayList<StrategyOrderRequest>()
    val leased = CopyOnWriteArrayList<List<Pair<String, String>>>()
    @Volatile var rejectCode: String? = null
    override fun place(userId: String, request: StrategyOrderRequest): OrderAnswer {
        orders += request
        val code = rejectCode
        return OrderAnswer.Answered(StrategyOrderResult(UuidV7.next().toString(), request.clientOrderId,
            if (code == null) "ACCEPTED" else "REJECTED", code?.let { "RISK_REJECTED" }, code, false))
    }
    override fun accountOf(userId: String, environment: String) = "0193a1f2-7c00-7000-8000-00000000a${environment.length}01"
    override fun consume(userId: String, token: String, strategyId: String) = token == "good-$strategyId"
    override fun send(symbols: List<Pair<String, String>>, leaseSeconds: Long): Map<Pair<String, String>, String> {
        leased += symbols
        return symbols.associateWith { "REALTIME" }
    }
    override fun regularOpen(market: Market) = true
}

/** 07 A12 통합 on real MySQL: ownership, step-up to turn on, one shot, kill switch, strategy limit, regular buy once a day. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "spring.kafka.bootstrap-servers=127.0.0.1:1",
    "pass.strategy.temporal.enabled=false", "pass.strategy.regular-buy.require-session=false",
])
class StrategyIntegrationTest {
    companion object {
        private val secret = ByteArray(32) { 7 }
        val fakes = Fakes()

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("strategy").withCopyFileToContainer(
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
        }
    }

    @TestConfiguration
    class Wiring {
        @Bean @Primary fun fakesBean(): Fakes = fakes
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var evaluator: QuoteEvaluator
    @Autowired lateinit var killSwitch: KillSwitchState
    @Autowired lateinit var readiness: StrategyReadiness
    @Autowired lateinit var regularBuys: RegularBuyRunner
    private val api = SignedApi({ port }, secret)

    private fun id() = UuidV7.next().toString()
    private fun create(user: String, body: Map<String, Any?>) = api.call("POST", "/api/v1/strategies", user, body)
    private fun enable(user: String, strategy: String, token: String? = "good-$strategy") =
        api.call("POST", "/api/v1/strategies/$strategy/enable", user, emptyMap<String, Any>(), headers = token?.let { mapOf("X-Step-Up-Token" to it) }.orEmpty())
    private fun quote(symbol: String, price: String, market: String = "DOMESTIC") =
        evaluator.onQuotes(listOf(LiveQuote(market, symbol, BigDecimal(price), BigDecimal("-1.2"), Instant.now(), "KIS")))
    private fun condition(name: String, symbol: String) = mapOf("name" to name, "kind" to "PRICE_CONDITION", "environment" to "kr-virtual",
        "symbol" to symbol, "params" to mapOf("trigger" to "PRICE_LTE", "triggerPrice" to "70000", "side" to "BUY", "orderType" to "MARKET", "quantity" to "2"))

    @BeforeEach
    fun ready() {
        killSwitch.update("GLOBAL", 0, false)
        killSwitch.markKnown()
        readiness.markReady()
        fakes.rejectCode = null
    }

    @Test
    fun `strategies belong to one user, names are unique per user, and turning on needs the password again`() {
        val user = id()
        val made = create(user, condition("싸게 사기", "005930"))
        assertThat(made.status).isEqualTo(201)
        val strategy = made.json["id"].asString()
        assertThat(made.json["enabled"].asBoolean()).isFalse()
        assertThat(create(user, condition("싸게 사기", "000660")).json["code"].asString()).isEqualTo("NAME_TAKEN")
        assertThat(create(id(), condition("싸게 사기", "000660")).status).isEqualTo(201)
        assertThat(create(user, condition("모의", "000660") + ("environment" to "kr-demo")).json["code"].asString()).isEqualTo("INVALID_ENVIRONMENT")
        assertThat(enable(id(), strategy).status).isEqualTo(404)
        val noToken = enable(user, strategy, token = null)
        assertThat(noToken.status).isEqualTo(428)
        assertThat(noToken.json["purpose"].asString()).isEqualTo("STRATEGY_ENABLE")
        assertThat(enable(user, strategy, token = "good-${id()}").status).isEqualTo(403)
        assertThat(enable(user, strategy).json["enabled"].asBoolean()).isTrue()
        assertThat(api.call("POST", "/api/v1/strategies/$strategy/disable", user, emptyMap<String, Any>()).json["stopReason"].asString()).isEqualTo("USER")
        assertThat(api.call("GET", "/api/v1/strategies", user).json["strategies"].size()).isEqualTo(1)
        assertThat(api.call("GET", "/api/v1/strategies", user, caller = "trade-server").status).isEqualTo(403)
    }

    @Test
    fun `a price condition orders once into the owner's virtual account, even when the same quote comes twice`() {
        val user = id()
        val strategy = create(user, condition("한 번만", "035420")).json["id"].asString()
        enable(user, strategy)
        refresh()
        quote("035420", "70100")
        quote("035420", "69900")
        quote("035420", "69900")
        await().until { jdbc.queryForObject("SELECT state FROM strategy WHERE id = ?", String::class.java, strategy) == "DONE" }
        val sent = fakes.orders.filter { it.clientOrderId == "co-$strategy-1" }
        assertThat(sent).hasSize(1)
        assertThat(sent.single().source).isEqualTo("strategy:$strategy")
        assertThat(sent.single().environment).isEqualTo("kr-virtual")
        assertThat(jdbc.queryForObject("SELECT order_result FROM signal_log WHERE client_order_id = ?", String::class.java, "co-$strategy-1")).isEqualTo("ACCEPTED")
        assertThat(enable(user, strategy).json["code"].asString()).isEqualTo("STRATEGY_DONE")
    }

    @Test
    fun `nothing is judged under the kill switch, and turning on is refused`() {
        val user = id()
        val strategy = create(user, condition("정지 중", "066570")).json["id"].asString()
        enable(user, strategy)
        refresh()
        killSwitch.update("STRATEGIES", 1, true)
        try {
            quote("066570", "60000")
            Thread.sleep(300)
            assertThat(fakes.orders.filter { it.clientOrderId == "co-$strategy-1" }).isEmpty()
            val other = create(user, condition("정지 중 2", "066570")).json["id"].asString()
            assertThat(enable(user, other).json["code"].asString()).isEqualTo("KILL_SWITCH_ON")
        } finally {
            killSwitch.update("STRATEGIES", 2, false)
        }
    }

    @Test
    fun `a strategy refused by its own risk limit is turned off, and a regular buy orders once a day`() {
        val user = id()
        fakes.rejectCode = "STRATEGY_DAILY_COUNT_EXCEEDED"
        val limited = create(user, condition("한도", "051910")).json["id"].asString()
        enable(user, limited)
        refresh()
        quote("051910", "65000")
        await().until { jdbc.queryForObject("SELECT stop_reason FROM strategy WHERE id = ?", String::class.java, limited) == "LIMIT_REACHED" }
        assertThat(jdbc.queryForObject("SELECT reject_code FROM signal_log WHERE strategy_id = ?", String::class.java, limited))
            .isEqualTo("STRATEGY_DAILY_COUNT_EXCEEDED")
        fakes.rejectCode = null
        val buy = create(user, mapOf("name" to "매일 모으기", "kind" to "REGULAR_BUY", "environment" to "kr-virtual", "symbol" to "005380",
            "params" to mapOf("amount" to "100000", "cycle" to "DAILY"))).json["id"].asString()
        enable(user, buy)
        assertThat(regularBuys.runOne(buy)).isEqualTo("NO_QUOTE")
        quote("005380", "30000")
        assertThat(regularBuys.runOne(buy)).isEqualTo("ORDERED")
        assertThat(regularBuys.runOne(buy)).isEqualTo("NOT_DUE")
        val sent = fakes.orders.filter { it.source == "strategy:$buy" }
        assertThat(sent).hasSize(1)
        assertThat(sent.single().quantity).isEqualTo("3")
        assertThat(sent.single().orderType).isEqualTo("MARKET")
    }

    @Autowired lateinit var strategyService: com.pass.strategy.application.StrategyService
    @Autowired lateinit var settler: com.pass.strategy.application.PriceConditionSettler

    @Test
    fun `T-1 a passing refusal tries again from the next day with a new number, a lasting one ends REJECTED, T-2 account limits turn off`() {
        val user = id()
        fakes.rejectCode = "MARKET_CLOSED"
        val closed = create(user, condition("장 마감", "000270")).json["id"].asString()
        enable(user, closed)
        refresh()
        quote("000270", "65000")
        await().until { jdbc.queryForObject("SELECT attempt FROM strategy WHERE id = ?", Int::class.java, closed) == 1 }
        val row = jdbc.queryForMap("SELECT state, enabled, retry_on, last_reject_code FROM strategy WHERE id = ?", closed)
        assertThat(row["state"] to row["enabled"]).isEqualTo("ACTIVE" to true)
        assertThat(row["retry_on"].toString()).isEqualTo(Market.DOMESTIC.dateOf(Instant.now()).plusDays(1).toString())
        assertThat(row["last_reject_code"]).isEqualTo("MARKET_CLOSED")
        refresh()
        quote("000270", "64000")
        Thread.sleep(300)
        assertThat(fakes.orders.filter { it.source == "strategy:$closed" }.map { it.clientOrderId }).containsExactly("co-$closed-1")
        val list = api.call("GET", "/api/v1/strategies", user).json["strategies"].first { it["id"].asString() == closed }
        assertThat(list["retryOn"].isNull).isFalse()
        fakes.rejectCode = "TICK_SIZE_INVALID"
        val final = create(user, condition("호가 틀림", "000271")).json["id"].asString()
        enable(user, final)
        refresh()
        quote("000271", "65000")
        await().until { jdbc.queryForObject("SELECT stop_reason FROM strategy WHERE id = ?", String::class.java, final) == "REJECTED" }
        fakes.rejectCode = "DAILY_AMOUNT_EXCEEDED"
        val account = create(user, condition("계좌 한도", "000272")).json["id"].asString()
        enable(user, account)
        refresh()
        quote("000272", "65000")
        await().until { jdbc.queryForObject("SELECT stop_reason FROM strategy WHERE id = ?", String::class.java, account) == "LIMIT_REACHED" }
        // Taken at first (CREATED), refused a moment later by the order event: settled again by the same table (T-1).
        fakes.rejectCode = null
        val late = create(user, condition("늦은 거절", "000273")).json["id"].asString()
        enable(user, late)
        refresh()
        quote("000273", "65000")
        await().until { jdbc.queryForObject("SELECT stop_reason FROM strategy WHERE id = ?", String::class.java, late) == "DONE" }
        settler.afterEvent(signals.byClientOrderId("co-$late-1")!!, "REJECTED", "KILL_SWITCH")
        val reopened = jdbc.queryForMap("SELECT state, enabled, attempt, last_reject_code FROM strategy WHERE id = ?", late)
        assertThat(listOf(reopened["state"], reopened["enabled"], reopened["attempt"], reopened["last_reject_code"]))
            .containsExactly("ACTIVE", true, 1, "KILL_SWITCH")
        assertThat(strategyService.withdrawn(user)).isEqualTo(2)
        assertThat(jdbc.queryForObject("SELECT stop_reason FROM strategy WHERE id = ?", String::class.java, closed)).isEqualTo("WITHDRAWN")
    }

    @Autowired lateinit var signals: com.pass.strategy.application.port.SignalStore

    @Test
    fun `an order event that came before trade's answer is never overwritten by the answer`() {
        val coid = "stg-${id()}"
        val row = signals.insert(com.pass.strategy.domain.SignalLog(id(), id(), id(), "BUY", "RULE_MATCHED", "{}", null, coid))
        // Found in the real run (2026-12-13): CREATED and SENDING came over Kafka before the HTTP answer.
        signals.find(row.id)!!.let { it.follow("o-1", "FILLED", null, 4); signals.save(it) }
        signals.answer(row.id, "o-1", "ACCEPTED", null)
        assertThat(jdbc.queryForObject("SELECT order_result FROM signal_log WHERE id = ?", String::class.java, row.id)).isEqualTo("FILLED")
        val fresh = signals.insert(com.pass.strategy.domain.SignalLog(id(), id(), id(), "BUY", "RULE_MATCHED", "{}", null, "stg-${id()}"))
        signals.answer(fresh.id, "o-2", "ACCEPTED", null)
        assertThat(jdbc.queryForObject("SELECT order_result FROM signal_log WHERE id = ?", String::class.java, fresh.id)).isEqualTo("ACCEPTED")
    }

    @Autowired lateinit var jumps: com.pass.strategy.application.PriceJumpDays

    /** A split whose new prices start on [day], or a dividend whose 배당락일 is [day]. */
    private fun schedule(type: String, status: String, day: java.time.LocalDate, symbol: String, jump: Boolean = true) =
        com.pass.contracts.event.CorporateActionSchedulePayload("0193a9c1-0000-7000-8000-$symbol${type.take(1)}", "ANNOUNCED", "DOMESTIC", symbol,
            type, day.plusDays(1), if (jump) day.minusDays(1) else day, "CALCULATED", if (jump) day else null, null, null, null, null, null, "KRW",
            jump, true, status, "DART", "list.json", Instant.now())

    @Test
    fun `07 A7 on a split day old price conditions end, new ones still fire, and rules rest with their bars dropped`() {
        val user = id()
        val today = Market.DOMESTIC.dateOf(Instant.now())
        val old = create(user, condition("분할 전 조건", "000100")).json["id"].asString()
        enable(user, old)
        jdbc.update("UPDATE strategy SET created_at = created_at - INTERVAL 2 DAY WHERE id = ?", old)
        val fresh = create(user, condition("분할 뒤 조건", "000100")).json["id"].asString()
        enable(user, fresh)
        val rule = create(user, mapOf("name" to "분할 날 규칙", "kind" to "RULE", "environment" to "kr-virtual", "symbol" to "000100",
            "params" to mapOf("conditions" to listOf(mapOf("type" to "PRICE_BELOW", "price" to "80000")), "side" to "BUY", "quantity" to "1"))).json["id"].asString()
        enable(user, rule)
        jumps.onSchedule(schedule("SPLIT", "SCHEDULED", today, "000100"), 2)
        jumps.onSchedule(schedule("SPLIT", "CANCELED", today, "000100"), 1) // older: dropped
        refresh()
        quote("000100", "14000")
        await().until { jdbc.queryForObject("SELECT state FROM strategy WHERE id = ?", String::class.java, fresh) == "DONE" }
        await().until { (jdbc.queryForObject("SELECT COUNT(*) FROM signal_log WHERE strategy_id = ? AND reason = 'CORPORATE_ACTION'", Int::class.java, rule) ?: 0) > 0 }
        assertThat(fakes.orders.filter { it.source == "strategy:$old" || it.source == "strategy:$rule" }).isEmpty()
        quote("000100", "14100")
        Thread.sleep(300)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM signal_log WHERE strategy_id = ? AND reason = 'CORPORATE_ACTION'", Int::class.java, rule))
            .isEqualTo(1) // one line a day, not one a minute
        val listed = api.call("GET", "/api/v1/strategies", user).json["strategies"].first { it["id"].asString() == rule }
        assertThat(listed["restingFor"].asString()).isEqualTo("SPLIT")
        assertThat(jumps.settleDue()).isEqualTo(1)
        val ended = jdbc.queryForMap("SELECT state, enabled, stop_reason, last_reject_code FROM strategy WHERE id = ?", old)
        assertThat(listOf(ended["state"], ended["enabled"], ended["stop_reason"], ended["last_reject_code"]))
            .containsExactly("DONE", false, "CORPORATE_ACTION", "SPLIT")
        assertThat(jumps.settleDue()).isEqualTo(0)
        assertThat(enable(user, old).json["code"].asString()).isEqualTo("STRATEGY_DONE")
        jumps.onSchedule(schedule("SPLIT", "CANCELED", today, "000100"), 3)
        assertThat(jumps.today(Market.DOMESTIC, "000100", Instant.now())).isNull()
    }

    @Test
    fun `07 A7 on a dividend's ex-date old price conditions wait for the next day, rules go on`() {
        val user = id()
        val today = Market.DOMESTIC.dateOf(Instant.now())
        val old = create(user, condition("배당락 전 조건", "000200")).json["id"].asString()
        enable(user, old)
        jdbc.update("UPDATE strategy SET created_at = created_at - INTERVAL 2 DAY WHERE id = ?", old)
        jumps.onSchedule(schedule("CASH_DIVIDEND", "SCHEDULED", today, "000200", jump = false), 1)
        refresh()
        quote("000200", "65000")
        Thread.sleep(300)
        assertThat(fakes.orders.filter { it.source == "strategy:$old" }).isEmpty()
        val listed = api.call("GET", "/api/v1/strategies", user).json["strategies"].first { it["id"].asString() == old }
        assertThat(listed["restingFor"].asString()).isEqualTo("CASH_DIVIDEND")
        assertThat(jumps.settleDue()).isEqualTo(0)
        assertThat(jdbc.queryForObject("SELECT state FROM strategy WHERE id = ?", String::class.java, old)).isEqualTo("ACTIVE")
        assertThat(jumps.today(Market.DOMESTIC, "000200", Instant.now())).isNull()
    }

    @Autowired lateinit var active: com.pass.strategy.application.ActiveStrategies

    private fun refresh() = active.refresh()

    private fun await(): Waiter = Waiter

    object Waiter {
        fun until(condition: () -> Boolean) {
            val deadline = System.currentTimeMillis() + 10_000
            while (!condition()) {
                check(System.currentTimeMillis() < deadline) { "condition not met in 10 s" }
                Thread.sleep(50)
            }
        }
    }
}
