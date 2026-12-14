package com.pass.broker.virtual

import com.pass.broker.virtual.application.AccountService
import com.pass.broker.virtual.application.FillEngine
import com.pass.broker.virtual.application.port.ConsumedEvent
import com.pass.broker.virtual.domain.TradePrice
import com.pass.core.UuidV7
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.random.Random
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** 09 12장 on real MySQL: ledger invariant, concurrency, idempotency, ownership (IDOR), fills, withdrawal. */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.broker-virtual.require-regular-session=false",
    "pass.broker-virtual.day-end.interval=1h",
])
class VirtualLedgerIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 7 }

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("broker_virtual")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
        }
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var engine: FillEngine
    @Autowired lateinit var dayEnd: com.pass.broker.virtual.application.DayEndCancel
    @Autowired lateinit var accountService: AccountService
    @Autowired lateinit var transactions: org.springframework.transaction.support.TransactionTemplate
    private val api = VirtualApi({ port }, secret)

    private fun newUser() = UuidV7.next().toString()
    private fun domestic(user: String): String =
        api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server").json["accounts"]
            .first { it["market"].asString() == "DOMESTIC" }["accountId"].asString()
    private fun place(user: String, order: Map<String, Any?>) = api.call("POST", "/internal/v1/broker/orders", user, order)
    private fun trade(price: String, symbol: String = "005930") =
        engine.onTrades(listOf(TradePrice("DOMESTIC", symbol, BigDecimal(price), Instant.now(), UuidV7.next().toString())))
    private fun decimal(sql: String, vararg args: Any): BigDecimal = jdbc.queryForObject(sql, BigDecimal::class.java, *args) ?: BigDecimal.ZERO

    /** 09 4.2 원장 규칙: the balance rows equal the sum of their ledger lines, and nothing is negative. */
    private fun assertLedgerMatches(accountId: String) {
        val cash = jdbc.queryForMap("SELECT total, reserved FROM cash_balance WHERE account_id = ?", accountId)
        assertThat(decimal("SELECT SUM(cash_delta) FROM ledger_entry WHERE account_id = ?", accountId)).isEqualByComparingTo(cash["total"] as BigDecimal)
        assertThat(decimal("SELECT SUM(reserved_delta) FROM ledger_entry WHERE account_id = ?", accountId)).isEqualByComparingTo(cash["reserved"] as BigDecimal)
        assertThat(cash["reserved"] as BigDecimal).isGreaterThanOrEqualTo(BigDecimal.ZERO)
        assertThat(cash["total"] as BigDecimal).isGreaterThanOrEqualTo(cash["reserved"] as BigDecimal)
        jdbc.queryForList("SELECT symbol, quantity, reserved_quantity FROM position WHERE account_id = ?", accountId).forEach { row ->
            val symbol = row["symbol"] as String
            assertThat(decimal("SELECT COALESCE(SUM(quantity_delta), 0) FROM ledger_entry WHERE account_id = ? AND symbol = ?", accountId, symbol))
                .isEqualByComparingTo(row["quantity"] as BigDecimal)
            assertThat(decimal("SELECT COALESCE(SUM(reserved_quantity_delta), 0) FROM ledger_entry WHERE account_id = ? AND symbol = ?", accountId, symbol))
                .isEqualByComparingTo(row["reserved_quantity"] as BigDecimal)
        }
        val open = decimal("SELECT COALESCE(SUM(reserved_cash), 0) FROM virtual_order WHERE account_id = ? AND status = 'ACCEPTED'", accountId)
        assertThat(open).isEqualByComparingTo(cash["reserved"] as BigDecimal)
    }

    @Test
    fun `accounts open once with the opening cash, and nobody else can see them`() {
        val user = newUser()
        val first = api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server")
        val again = api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server")
        assertThat(first.json["accounts"].size()).isEqualTo(3) // DOMESTIC, OVERSEAS and CRYPTO (19-d C-1)
        assertThat(again.json["accounts"].toString()).isEqualTo(first.json["accounts"].toString())
        val account = domestic(user)
        val mine = api.call("GET", "/internal/v1/broker/accounts/$account/balance", user, caller = "account-server")
        assertThat(mine.status).withFailMessage(mine.json.toString()).isEqualTo(200)
        assertThat(BigDecimal(mine.json["summary"]["cash"].asString())).isEqualByComparingTo("10000000")
        assertThat(mine.json["environment"].asString()).isEqualTo("kr-virtual")
        assertThat(api.call("GET", "/internal/v1/broker/accounts/$account/balance", newUser(), caller = "account-server").status).isEqualTo(404)
        assertThat(api.call("GET", "/internal/v1/broker/accounts/$account/orders", newUser(), caller = "account-server").status).isEqualTo(404)
        assertThat(place(newUser(), api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "1000")).status).isEqualTo(404)
        assertLedgerMatches(account)
    }

    @Test
    fun `the copy's read never opens an account, and only account-server may use it (보안 L-27)`() {
        val stranger = newUser()
        val read = api.call("GET", "/internal/v1/broker/accounts/existing", stranger, caller = "account-server")
        assertThat(read.status).isEqualTo(200)
        assertThat(read.json["accounts"].size()).isEqualTo(0)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM virtual_account WHERE user_id = ?", Int::class.java, stranger)).isEqualTo(0)
        assertThat(api.call("GET", "/internal/v1/broker/accounts/existing", stranger, caller = "trade-server").status).isEqualTo(403)
        // An existing user's accounts come back as they are.
        val user = newUser()
        domestic(user)
        assertThat(api.call("GET", "/internal/v1/broker/accounts/existing", user, caller = "account-server").json["accounts"].size()).isEqualTo(3)
    }

    @Test
    fun `only trade may send orders, only virtual environments are accepted`() {
        val user = newUser()
        val account = domestic(user)
        val order = api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "1000")
        assertThat(api.call("POST", "/internal/v1/broker/orders", user, order, caller = "account-server").status).isEqualTo(403)
        assertThat(place(user, order + ("environment" to "kr-demo")).json["code"].asString()).isEqualTo("INVALID_ENVIRONMENT")
        assertThat(place(user, order + ("environment" to "kr-live")).status).isEqualTo(403)
        assertThat(place(null.toString().takeIf { false } ?: user, order + ("quantity" to "0")).status).isEqualTo(400)
        assertThat(api.call("POST", "/internal/v1/broker/orders", null, order).json["code"].asString()).isEqualTo("USER_REQUIRED")
    }

    @Test
    fun `the same brokerRequestId is answered again without a second reservation`() {
        val user = newUser()
        val account = domestic(user)
        val order = api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "10", "70000")
        val first = place(user, order)
        val again = place(user, order)
        assertThat(first.json["outcome"].asString()).isEqualTo("ACCEPTED")
        assertThat(again.json["replayed"].asBoolean()).isTrue()
        assertThat(place(user, order + ("price" to "71000")).status).isEqualTo(409)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entry WHERE order_id = ?", Int::class.java, order["orderId"])).isEqualTo(1)
        assertLedgerMatches(account)
    }

    @Test
    fun `concurrent buys never hold more than the cash (09 12장 동시성)`() {
        val user = newUser()
        val account = domestic(user)
        val pool = Executors.newFixedThreadPool(8)
        val results = pool.invokeAll((1..8).map { Callable { place(user, api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "30", "100000")) } })
            .map { it.get().json }
        pool.shutdown()
        assertThat(results.count { it["outcome"].asString() == "ACCEPTED" }).isEqualTo(3)
        assertThat(results.filter { it["outcome"].asString() == "REJECTED" }.map { it["brokerCode"].asString() }.toSet()).containsExactly("INSUFFICIENT_CASH")
        assertLedgerMatches(account)
    }

    @Test
    fun `fills, sells and cancels keep the ledger equal to the balances and send broker_execution`() {
        val user = newUser()
        val account = domestic(user)
        val buy = UuidV7.next().toString()
        place(user, api.order(buy, account, "BUY", "LIMIT", "10", "70000", symbol = "000660"))
        trade("70100", "000660")
        assertThat(status(buy)).isEqualTo("ACCEPTED")
        trade("69900", "000660")
        trade("69800", "000660")
        assertThat(status(buy)).isEqualTo("FILLED")
        // 결정 B5 수수료 0.0140527%: 700,000원 × 0.000140527 = 98.37 → 98원(버림). 사는 쪽엔 세금 없음.
        assertThat(decimal("SELECT total FROM cash_balance WHERE account_id = ?", account)).isEqualByComparingTo("9299902")
        val sell = UuidV7.next().toString()
        assertThat(place(user, api.order(sell, account, "SELL", "LIMIT", "11", "71000", symbol = "000660")).json["brokerCode"].asString())
            .isEqualTo("INSUFFICIENT_QUANTITY")
        place(user, api.order(sell.replaceRange(30, 36, "aaaaaa"), account, "SELL", "LIMIT", "4", "71000", symbol = "000660"))
        val cancel = UuidV7.next().toString()
        place(user, api.order(cancel, account, "BUY", "LIMIT", "1", "1000", symbol = "000660"))
        val canceled = api.call("POST", "/internal/v1/broker/orders/cancel", user,
            mapOf("brokerRequestId" to "x:1", "orderId" to cancel, "accountId" to account, "environment" to "kr-virtual", "targetBrokerOrderKey" to cancel))
        assertThat(canceled.json["outcome"].asString()).isEqualTo("ACCEPTED")
        trade("71500", "000660")
        assertThat(decimal("SELECT quantity FROM position WHERE account_id = ? AND symbol = '000660'", account)).isEqualByComparingTo("6")
        assertThat(jdbc.queryForList("SELECT type FROM outbox WHERE aggregate_id IN (?, ?)", String::class.java, buy, cancel))
            .containsExactlyInAnyOrder("broker.execution.fill", "broker.execution.cancel-accepted")
        assertLedgerMatches(account)
    }

    @Test
    fun `a limit buy that crosses on arrival fills at the market price, one that waited fills at its limit (P-03)`() {
        val user = newUser()
        val account = domestic(user)
        trade("113700", "005380")
        val crossing = UuidV7.next().toString()
        place(user, api.order(crossing, account, "BUY", "LIMIT", "1", "115000", symbol = "005380"))
        assertThat(jdbc.queryForObject("SELECT marketable_on_entry FROM virtual_order WHERE order_id = ?", Boolean::class.java, crossing)).isTrue()
        val resting = UuidV7.next().toString()
        place(user, api.order(resting, account, "BUY", "LIMIT", "1", "113000", symbol = "005380"))
        trade("113600", "005380")
        assertThat(decimal("SELECT average_fill_price FROM virtual_order WHERE order_id = ?", crossing)).isEqualByComparingTo("113600")
        assertThat(status(resting)).isEqualTo("ACCEPTED")
        trade("112900", "005380")
        assertThat(decimal("SELECT average_fill_price FROM virtual_order WHERE order_id = ?", resting)).isEqualByComparingTo("113000")
        // G-4: marked crossing on arrival, but the next price moved away first → it rested, so it later fills at its limit.
        val missed = UuidV7.next().toString()
        place(user, api.order(missed, account, "BUY", "LIMIT", "1", "113000", symbol = "005380"))
        assertThat(jdbc.queryForObject("SELECT marketable_on_entry FROM virtual_order WHERE order_id = ?", Boolean::class.java, missed)).isTrue()
        trade("113500", "005380")
        assertThat(jdbc.queryForObject("SELECT marketable_on_entry FROM virtual_order WHERE order_id = ?", Boolean::class.java, missed)).isFalse()
        trade("112500", "005380")
        assertThat(decimal("SELECT average_fill_price FROM virtual_order WHERE order_id = ?", missed)).isEqualByComparingTo("113000")
        assertLedgerMatches(account)
    }

    @Test
    fun `open orders of an earlier trade day are canceled at day end and release what they held (P-10)`() {
        val user = newUser()
        val account = domestic(user)
        val old = UuidV7.next().toString()
        val fresh = UuidV7.next().toString()
        place(user, api.order(old, account, "BUY", "LIMIT", "10", "1000", symbol = "035420"))
        place(user, api.order(fresh, account, "BUY", "LIMIT", "10", "1000", symbol = "035420"))
        jdbc.update("UPDATE virtual_order SET trade_date = DATE_SUB(trade_date, INTERVAL 1 DAY) WHERE order_id = ?", old)
        assertThat(dayEnd.run(com.pass.core.Market.DOMESTIC)).isEqualTo(1)
        assertThat(status(old)).isEqualTo("CANCELED")
        assertThat(status(fresh)).isEqualTo("ACCEPTED")
        assertThat(jdbc.queryForObject("SELECT payload FROM outbox WHERE aggregate_id = ? AND type = 'broker.execution.cancel-accepted'",
            String::class.java, old)).contains("\"reason\": \"DAY_END\"")
        assertThat(dayEnd.run(com.pass.core.Market.DOMESTIC)).isZero()
        assertLedgerMatches(account)
        // E-2: ledger lines are never changed or removed.
        org.assertj.core.api.Assertions.assertThatThrownBy { jdbc.update("DELETE FROM ledger_entry WHERE account_id = ?", account) }
            .hasMessageContaining("insert-only")
    }

    @Test
    fun `a domestic ETF sale pays no sell tax, a stock sale and an order of unknown type pay 0_20 percent (B5)`() {
        val user = newUser()
        val account = domestic(user)
        fun round(symbol: String, type: String?): String {
            val buy = UuidV7.next().toString()
            place(user, api.order(buy, account, "BUY", "LIMIT", "100", "10000", symbol = symbol) + ("instrumentType" to type))
            trade("10000", symbol)
            val sell = UuidV7.next().toString()
            place(user, api.order(sell, account, "SELL", "LIMIT", "100", "10000", symbol = symbol) + ("instrumentType" to type))
            trade("10000", symbol)
            assertThat(status(sell)).isEqualTo("FILLED")
            return sell
        }
        val etf = round("069500", "ETF")
        val stock = round("005935", "STOCK")
        val unknown = round("000270", null)
        assertThat(jdbc.queryForObject("SELECT instrument_type FROM virtual_order WHERE order_id = ?", String::class.java, etf)).isEqualTo("ETF")
        // 1,000,000원 매도: 수수료 140원은 모두 같고, 매도세 2,000원은 ETF에 없다
        fun tax(order: String) = decimal("SELECT tax FROM virtual_fill WHERE order_id = ?", order)
        assertThat(tax(etf)).isEqualByComparingTo("0")
        assertThat(tax(stock)).isEqualByComparingTo("2000")
        assertThat(tax(unknown)).isEqualByComparingTo("2000")
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_entry WHERE order_id = ? AND entry_type = 'TAX'", Int::class.java, etf)).isZero()
        assertThat(decimal("SELECT fee FROM virtual_fill WHERE order_id = ?", etf)).isEqualByComparingTo("140")
        // A type that is not upper-case letters is refused before anything is stored.
        val bad = api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "10000", symbol = "069500") + ("instrumentType" to "etf;")
        assertThat(place(user, bad).status).isEqualTo(400)
        assertLedgerMatches(account)
    }

    @Test
    fun `one order is answered to its owner only, and an unknown order is 404 ORDER_NOT_FOUND (결정 C3)`() {
        val user = newUser()
        val account = domestic(user)
        val order = UuidV7.next().toString()
        place(user, api.order(order, account, "BUY", "LIMIT", "1", "1000", symbol = "035720"))
        fun read(who: String, id: String, acc: String = account) =
            api.call("GET", "/internal/v1/broker/accounts/$acc/orders/$id", who, caller = "account-server")
        val mine = read(user, order)
        assertThat(mine.status).isEqualTo(200)
        assertThat(mine.json["status"].asString()).isEqualTo("ACCEPTED")
        assertThat(read(user, UuidV7.next().toString()).json["code"].asString()).isEqualTo("ORDER_NOT_FOUND")
        assertThat(read(newUser(), order).json["code"].asString()).isEqualTo("ACCOUNT_NOT_FOUND")
        // The same order asked under the user's other account is not there.
        val overseas = api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server").json["accounts"]
            .first { it["market"].asString() == "OVERSEAS" }["accountId"].asString()
        assertThat(read(user, order, overseas).json["code"].asString()).isEqualTo("ORDER_NOT_FOUND")
    }

    @Test
    fun `a market buy without a fresh price is refused`() {
        val user = newUser()
        val account = domestic(user)
        val result = place(user, api.order(UuidV7.next().toString(), account, "BUY", "MARKET", "1", null, symbol = "035720"))
        assertThat(result.json["brokerCode"].asString()).isEqualTo("QUOTE_UNAVAILABLE")
        trade("50000", "035720")
        val order = UuidV7.next().toString()
        assertThat(place(user, api.order(order, account, "BUY", "MARKET", "2", null, symbol = "035720")).json["outcome"].asString()).isEqualTo("ACCEPTED")
        // 50,000 × 2 × 1.05 = 105,000 + 수수료 14.76 → 15원(잡아 두는 금액은 올림, B5)
        assertThat(decimal("SELECT reserved_cash FROM virtual_order WHERE order_id = ?", order)).isEqualByComparingTo("105015")
        trade("50500", "035720")
        assertThat(status(order)).isEqualTo("FILLED")
        assertLedgerMatches(account)
    }

    @Test
    fun `random orders, fills and cancels never break the ledger (09 12장 원장 불변식)`() {
        val user = newUser()
        val account = domestic(user)
        val random = Random(42)
        val open = mutableListOf<String>()
        repeat(120) {
            when (random.nextInt(4)) {
                0, 1 -> UuidV7.next().toString().also { id ->
                    val side = if (random.nextBoolean()) "BUY" else "SELL"
                    if (place(user, api.order(id, account, side, "LIMIT", "${random.nextInt(1, 20)}", "${random.nextInt(95, 106) * 100}",
                            symbol = "005380")).json["outcome"].asString() == "ACCEPTED") open += id
                }
                2 -> trade("${random.nextInt(95, 106) * 100}", "005380")
                else -> if (open.isNotEmpty()) open.removeAt(random.nextInt(open.size)).let { id ->
                    api.call("POST", "/internal/v1/broker/orders/cancel", user, mapOf("brokerRequestId" to "c$id:1", "orderId" to id,
                        "accountId" to account, "environment" to "kr-virtual", "targetBrokerOrderKey" to id))
                }
            }
        }
        assertLedgerMatches(account)
    }

    @Test
    fun `withdrawal cancels open orders, releases the cash and closes the accounts once`() {
        val user = newUser()
        val account = domestic(user)
        place(user, api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "10", "1000"))
        val event = ConsumedEvent(UuidV7.next().toString(), "auth.user.withdrawn", "auth.user", 0, 1, user, 2)
        accountService.onWithdrawn("test", event, user)
        accountService.onWithdrawn("test", event, user)
        assertThat(jdbc.queryForList("SELECT status FROM virtual_account WHERE user_id = ?", String::class.java, user)).containsOnly("CLOSED")
        assertThat(decimal("SELECT reserved FROM cash_balance WHERE account_id = ?", account)).isEqualByComparingTo("0")
        assertThat(api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server").json["accounts"].size()).isEqualTo(0)
        assertLedgerMatches(account)
    }

    /**
     * 보안 점검 L-16: a withdrawal that holds the account row while a new order arrives. Before the fix the order read the
     * account without waiting and was accepted into the closing account (an open order left on a CLOSED account).
     */
    @Test
    fun `an order arriving while the account is being closed waits and is refused, never left open`() {
        val user = newUser()
        val account = domestic(user)
        val closing = Executors.newSingleThreadExecutor()
        val locked = java.util.concurrent.CountDownLatch(1)
        val done = closing.submit {
            transactions.executeWithoutResult {
                jdbc.queryForList("SELECT status FROM virtual_account WHERE account_id = ? FOR UPDATE", account)
                locked.countDown()
                Thread.sleep(700)
                jdbc.update("UPDATE virtual_account SET status = 'CLOSED', closed_at = UTC_TIMESTAMP(6) WHERE account_id = ?", account)
            }
        }
        locked.await()
        val orderId = UuidV7.next().toString()
        val answer = place(user, api.order(orderId, account, "BUY", "LIMIT", "1", "1000"))
        done.get()
        closing.shutdown()
        assertThat(answer.status).isIn(200, 404)
        assertThat(jdbc.queryForList("SELECT status FROM virtual_order WHERE account_id = ? AND status = 'ACCEPTED'", String::class.java, account)).isEmpty()
        assertLedgerMatches(account)
    }

    /** 09 9장 원장 대사: a matching ledger passes; a broken balance row stops the account's new orders, never "fixed". */
    @Test
    fun `the daily ledger check finds a balance that differs from its ledger and stops that account's orders`() {
        val user = newUser()
        val account = domestic(user)
        place(user, api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "1000"))
        val first = api.call("POST", "/internal/v1/broker/admin/ledger-check?market=DOMESTIC", null, caller = "admin-server")
        assertThat(first.status).isEqualTo(200)
        assertThat(jdbc.queryForObject("SELECT result FROM ledger_check WHERE account_id = ?", String::class.java, account)).isEqualTo("MATCH")
        assertThat(api.call("POST", "/internal/v1/broker/admin/ledger-check?market=DOMESTIC", null, caller = "trade-server").status).isEqualTo(403)
        jdbc.update("UPDATE cash_balance SET total = total + 1 WHERE account_id = ?", account)
        api.call("POST", "/internal/v1/broker/admin/ledger-check?market=DOMESTIC", null, caller = "admin-server")
        assertThat(jdbc.queryForObject("SELECT order_hold FROM virtual_account WHERE account_id = ?", String::class.java, account))
            .isEqualTo("LEDGER_MISMATCH")
        val refused = place(user, api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "1000"))
        assertThat(refused.json["brokerCode"].asString()).isEqualTo("ACCOUNT_ON_HOLD")
        // 12단계: operators see the hold, and lifting it re-checks first — still different = 409 and the hold stays.
        val holds = api.call("GET", "/internal/v1/broker/admin/holds", null, caller = "admin-server")
        val held = holds.json["holds"].firstOrNull { it["accountId"].asString() == account }
        assertThat(held?.get("differences")?.toString()).isEqualTo("[\"cash\"]")
        val release = "/internal/v1/broker/admin/accounts/$account/release-hold"
        assertThat(api.call("POST", release, null, caller = "account-server").status).isEqualTo(403)
        val checksBefore = jdbc.queryForObject("SELECT COUNT(*) FROM ledger_check WHERE account_id = ?", Int::class.java, account)!!
        val still = api.call("POST", release, null, caller = "admin-server")
        assertThat(still.status).isEqualTo(409)
        assertThat(still.json["code"].asString()).isEqualTo("LEDGER_STILL_MISMATCHED")
        // 아키텍처 Q-4: the refused release's own check stays recorded (09 9장 "ledger_check에 한 줄").
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM ledger_check WHERE account_id = ?", Int::class.java, account)).isEqualTo(checksBefore + 1)
        jdbc.update("UPDATE cash_balance SET total = total - 1 WHERE account_id = ?", account)
        val released = api.call("POST", release, null, caller = "admin-server")
        assertThat(released.status).isEqualTo(200)
        assertThat(released.json["released"].asBoolean()).isTrue()
        assertThat(jdbc.queryForObject("SELECT order_hold FROM virtual_account WHERE account_id = ?", String::class.java, account)).isNull()
        assertThat(api.call("POST", release, null, caller = "admin-server").json["released"].asBoolean()).isFalse()
        val after = place(user, api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "1000"))
        assertThat(after.json["brokerCode"]?.asString()).isNotEqualTo("ACCOUNT_ON_HOLD")
    }

    private fun status(orderId: String) = jdbc.queryForObject("SELECT status FROM virtual_order WHERE order_id = ?", String::class.java, orderId)
}
