package com.pass.broker.virtual

import com.pass.broker.virtual.application.FillEngine
import com.pass.broker.virtual.application.LedgerReconciler
import com.pass.broker.virtual.domain.TradePrice
import com.pass.core.Market
import com.pass.core.UuidV7
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Instant
import java.util.Base64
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

/**
 * 권리 반영 (아키텍처 F-11, 09 4.2-2) on real MySQL: who is entitled (the ledger before the ex-date), 15.4% withholding with
 * 10원 cuts, the same step twice changes nothing, a split cancels the symbol's open orders and pays the part under one share,
 * and the nightly ledger check still matches. Numbers are checked by hand in the comments.
 */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.broker-virtual.require-regular-session=false",
    "pass.broker-virtual.day-end.interval=1h",
])
class CorporateActionIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 5 }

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
    @Autowired lateinit var reconciler: LedgerReconciler
    private val api = VirtualApi({ port }, secret)

    private fun domestic(user: String): String =
        api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server").json["accounts"]
            .first { it["market"].asString() == "DOMESTIC" }["accountId"].asString()
    private fun trade(price: String, symbol: String) =
        engine.onTrades(listOf(TradePrice("DOMESTIC", symbol, BigDecimal(price), Instant.now(), UuidV7.next().toString())))
    private fun buy(user: String, account: String, symbol: String, quantity: String, price: String) {
        trade(price, symbol)
        api.call("POST", "/internal/v1/broker/orders", user, api.order(UuidV7.next().toString(), account, "BUY", "MARKET", quantity, null, symbol = symbol))
        trade(price, symbol)
    }
    private fun decimal(sql: String, vararg args: Any): BigDecimal = jdbc.queryForObject(sql, BigDecimal::class.java, *args) ?: BigDecimal.ZERO
    private fun cash(account: String) = decimal("SELECT total FROM cash_balance WHERE account_id = ?", account)
    private fun apply(body: Map<String, Any?>, caller: String = "corporate-action-server") =
        api.call("POST", "/internal/v1/broker/corporate-actions/apply", null, body, caller)
    private fun dividend(actionId: String, step: String, symbol: String, cutoff: Instant) = linkedMapOf(
        "actionId" to actionId, "step" to step, "market" to "DOMESTIC", "symbol" to symbol, "actionType" to "CASH_DIVIDEND",
        "cutoff" to cutoff.toString(), "payDate" to "2027-04-20", "cashPerShare" to "361", "currency" to "KRW",
    )

    @Test
    fun `a dividend reaches the holders before the ex-date once, withheld 15·4 percent, and the ledger still matches`() {
        val (a, b, c) = List(3) { UuidV7.next().toString() }
        val (accountA, accountB, accountC) = listOf(a, b, c).map(::domestic)
        buy(a, accountA, "005930", "10", "70000")
        buy(b, accountB, "005930", "7", "70000")
        val cutoff = Instant.now()
        Thread.sleep(5)
        buy(c, accountC, "005930", "3", "70000")    // bought on the ex-date: no dividend
        val action = UuidV7.next().toString()

        assertThat(apply(dividend(action, "ENTITLE", "005930", cutoff), caller = "account-server").status).isEqualTo(403)
        val first = apply(dividend(action, "ENTITLE", "005930", cutoff)).json
        assertThat(first["accounts"].asInt() to first["applied"].asInt()).isEqualTo(2 to 2)
        assertThat(apply(dividend(action, "ENTITLE", "005930", cutoff)).json["already"].asInt()).isEqualTo(2)
        val beforeA = cash(accountA)
        val beforeB = cash(accountB)

        assertThat(apply(dividend(action, "PAY", "005930", cutoff)).json["applied"].asInt()).isEqualTo(2)
        assertThat(apply(dividend(action, "PAY", "005930", cutoff)).json["applied"].asInt()).isEqualTo(0)
        // A: 10 × 361 = 3,610; 소득세 505.4 → 500, 지방세 50 → 50; 입금 3,060
        assertThat(cash(accountA) - beforeA).isEqualByComparingTo("3060")
        // B: 7 × 361 = 2,527; 소득세 353.78 → 350, 지방세 35 → 30; 입금 2,147
        assertThat(cash(accountB) - beforeB).isEqualByComparingTo("2147")
        assertThat(decimal("SELECT COUNT(*) FROM corporate_action_entry WHERE account_id = ?", accountC)).isEqualByComparingTo("0")
        assertThat(jdbc.queryForList("SELECT entry_type FROM ledger_entry WHERE account_id = ? AND action_id = ? ORDER BY entry_type",
            String::class.java, accountA, action)).containsExactly("DIVIDEND", "TAX")

        val list = api.call("GET", "/internal/v1/broker/accounts/$accountA/corporate-actions", a, caller = "account-server")
        assertThat(list.json["entries"][0]["netAmount"].asString()).isEqualTo("3060")
        assertThat(list.json["entries"][0]["status"].asString()).isEqualTo("PAID")
        assertThat(api.call("GET", "/internal/v1/broker/accounts/$accountA/corporate-actions", b, caller = "account-server").status).isEqualTo(404)
        assertThat(decimal("SELECT COUNT(*) FROM outbox WHERE type = 'broker.account.corporate-action'")).isEqualByComparingTo("4")
        assertThat(reconciler.run(Market.DOMESTIC).mismatched).isEqualTo(0)
    }

    @Test
    fun `a split cancels the symbol's open orders and keeps the cost, a reverse split pays the part under one share`() {
        val user = UuidV7.next().toString()
        val account = domestic(user)
        buy(user, account, "000660", "10", "70000")
        buy(user, account, "035720", "7", "30000")
        val resting = UuidV7.next().toString()
        api.call("POST", "/internal/v1/broker/orders", user, api.order(resting, account, "SELL", "LIMIT", "5", "99000", symbol = "000660"))
        val held = api.call("GET", "/internal/v1/broker/corporate-actions/held-symbols?market=DOMESTIC", null, caller = "corporate-action-server")
        val symbols = held.json["symbols"]
        assertThat((0 until symbols.size()).map { symbols[it].asString() }).contains("000660", "035720")

        val split = UuidV7.next().toString()
        val body = linkedMapOf("actionId" to split, "step" to "ADJUST", "market" to "DOMESTIC", "symbol" to "000660",
            "actionType" to "SPLIT", "ratioFrom" to "1", "ratioTo" to "50")
        assertThat(apply(body).json["applied"].asInt()).isEqualTo(1)
        assertThat(apply(body).json["already"].asInt()).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT status FROM virtual_order WHERE order_id = ?", String::class.java, resting)).isEqualTo("CANCELED")
        // 10주 × 50 = 500주, 평균 70,000 ÷ 50 = 1,400
        assertThat(decimal("SELECT quantity FROM position WHERE account_id = ? AND symbol = '000660'", account)).isEqualByComparingTo("500")
        assertThat(decimal("SELECT average_price FROM position WHERE account_id = ? AND symbol = '000660'", account)).isEqualByComparingTo("1400")

        val before = cash(account)
        val merge = UuidV7.next().toString()
        assertThat(apply(linkedMapOf("actionId" to merge, "step" to "ADJUST", "market" to "DOMESTIC", "symbol" to "035720",
            "actionType" to "REVERSE_SPLIT", "ratioFrom" to "5", "ratioTo" to "1")).json["applied"].asInt()).isEqualTo(1)
        // 7주 ÷ 5 = 1.4 → 1주, 평균 30,000 × 5 = 150,000; 0.4주 × 150,000 = 60,000원 입금
        assertThat(decimal("SELECT quantity FROM position WHERE account_id = ? AND symbol = '035720'", account)).isEqualByComparingTo("1")
        assertThat(decimal("SELECT average_price FROM position WHERE account_id = ? AND symbol = '035720'", account)).isEqualByComparingTo("150000")
        assertThat(cash(account) - before).isEqualByComparingTo("60000")
        assertThat(apply(body + ("ratioTo" to "0")).status).isEqualTo(400)
        assertThat(reconciler.run(Market.DOMESTIC).mismatched).isEqualTo(0)
    }
}
