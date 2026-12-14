package com.pass.broker.virtual

import com.pass.broker.virtual.application.port.MarketHours
import com.pass.core.Market
import com.pass.core.UuidV7
import java.math.BigDecimal
import java.nio.file.Path
import java.util.Base64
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

/** The market's session as the test sets it: true = open, false = closed, null = instrument does not answer. */
class SettableHours : MarketHours {
    @Volatile var answer: Boolean? = false
    override fun open(market: Market): Boolean? = if (market.continuous) true else answer
}

/**
 * 계좌 초기화 (결정 B4, 09 4.2-1; coins C-15) on real MySQL with the session check ON: only while the market is closed
 * (coins any time), once a day per market, open orders canceled, the old round kept and closed, the next round opened.
 */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.broker-virtual.require-regular-session=true",
    "pass.broker-virtual.day-end.interval=1h",
])
class AccountResetIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 11 }
        val hours = SettableHours()

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("broker_virtual")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(secret) }
        }
    }

    @TestConfiguration
    class Wiring {
        @Bean @Primary fun settableHours(): MarketHours = hours
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    private val api = VirtualApi({ port }, secret)

    private fun account(user: String, market: String) = api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server")
        .json["accounts"].first { it["market"].asString() == market }
    private fun reset(user: String?, accountId: String, caller: String = "account-server") =
        api.call("POST", "/internal/v1/broker/accounts/$accountId/reset", user, caller = caller)
    private fun decimal(sql: String, vararg args: Any): BigDecimal = jdbc.queryForObject(sql, BigDecimal::class.java, *args) ?: BigDecimal.ZERO

    @Test
    fun `a closed market resets once a day into a new round, canceling open orders and keeping the old round`() {
        val user = UuidV7.next().toString()
        val old = account(user, "DOMESTIC")
        assertThat(old["generation"].asInt()).isEqualTo(1)
        val oldId = old["accountId"].asString()
        hours.answer = true
        val order = UuidV7.next().toString()
        assertThat(api.call("POST", "/internal/v1/broker/orders", user, api.order(order, oldId, "BUY", "LIMIT", "10", "10000"))
            .json["outcome"].asString()).isEqualTo("ACCEPTED")
        // 장중·장 여부를 모를 때는 거부, 아무것도 바뀌지 않음
        assertThat(reset(user, oldId).json["code"].asString()).isEqualTo("RESET_MARKET_OPEN")
        hours.answer = null
        assertThat(reset(user, oldId).status).isEqualTo(409)
        assertThat(jdbc.queryForObject("SELECT status FROM virtual_order WHERE order_id = ?", String::class.java, order)).isEqualTo("ACCEPTED")
        // 남의 계좌는 404, account-server 말고는 403
        assertThat(reset(UuidV7.next().toString(), oldId).status).isEqualTo(404)
        assertThat(reset(user, oldId, caller = "trade-server").status).isEqualTo(403)

        hours.answer = false
        val done = reset(user, oldId)
        assertThat(done.status).withFailMessage(done.json.toString()).isEqualTo(200)
        val newId = done.json["accountId"].asString()
        assertThat(done.json["generation"].asInt()).isEqualTo(2)
        assertThat(done.json["canceledOrders"].asInt()).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT status FROM virtual_order WHERE order_id = ?", String::class.java, order)).isEqualTo("CANCELED")
        val closed = jdbc.queryForMap("SELECT status, close_reason FROM virtual_account WHERE account_id = ?", oldId)
        assertThat(closed).containsEntry("status", "CLOSED").containsEntry("close_reason", "RESET")
        val fresh = jdbc.queryForMap("SELECT status, generation, previous_account_id FROM virtual_account WHERE account_id = ?", newId)
        assertThat(fresh).containsEntry("status", "OPEN").containsEntry("generation", 2).containsEntry("previous_account_id", oldId)
        assertThat(decimal("SELECT total FROM cash_balance WHERE account_id = ?", newId)).isEqualByComparingTo("10000000")
        assertThat(decimal("SELECT reserved FROM cash_balance WHERE account_id = ?", oldId)).isEqualByComparingTo("0")
        assertThat(jdbc.queryForList("SELECT type FROM outbox WHERE aggregate_id IN (?, ?)", String::class.java, order, oldId))
            .containsExactlyInAnyOrder("broker.execution.cancel-accepted", "broker.account.reset")
        assertThat(jdbc.queryForObject("SELECT payload FROM outbox WHERE aggregate_id = ? AND type = 'broker.execution.cancel-accepted'",
            String::class.java, order)).contains("\"reason\": \"ACCOUNT_RESET\"")
        // 목록에는 새 회차만, 옛 계좌 주문은 ACCOUNT_CLOSED
        val now = account(user, "DOMESTIC")
        assertThat(now["accountId"].asString()).isEqualTo(newId)
        assertThat(now["generation"].asInt()).isEqualTo(2)
        hours.answer = true
        assertThat(api.call("POST", "/internal/v1/broker/orders", user, api.order(UuidV7.next().toString(), oldId, "BUY", "LIMIT", "1", "10000"))
            .json["brokerCode"].asString()).isEqualTo("ACCOUNT_CLOSED")
        // 하루 1번: 새 회차를 오늘 또 초기화하면 거부. 옛 계좌로 다시 부르면 ACCOUNT_CLOSED
        hours.answer = false
        assertThat(reset(user, newId).json["code"].asString()).isEqualTo("RESET_ALREADY_TODAY")
        assertThat(reset(user, oldId).json["code"].asString()).isEqualTo("ACCOUNT_CLOSED")
        // 다른 시장은 따로: 미국 계좌는 오늘 처음이라 된다
        assertThat(reset(user, account(user, "OVERSEAS")["accountId"].asString()).status).isEqualTo(200)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM virtual_account WHERE user_id = ?", Int::class.java, user)).isEqualTo(5)
    }

    @Test
    fun `a coin account resets while stock markets are open (C-15), once a day in Seoul`() {
        val user = UuidV7.next().toString()
        hours.answer = true
        val coin = account(user, "CRYPTO")["accountId"].asString()
        val done = reset(user, coin)
        assertThat(done.status).withFailMessage(done.json.toString()).isEqualTo(200)
        assertThat(done.json["environment"].asString()).isEqualTo("crypto-virtual")
        assertThat(decimal("SELECT total FROM cash_balance WHERE account_id = ?", done.json["accountId"].asString())).isEqualByComparingTo("10000000")
        assertThat(reset(user, done.json["accountId"].asString()).json["code"].asString()).isEqualTo("RESET_ALREADY_TODAY")
        // 주식 계좌는 장중이라 거부
        assertThat(reset(user, account(user, "DOMESTIC")["accountId"].asString()).json["code"].asString()).isEqualTo("RESET_MARKET_OPEN")
    }

    @Test
    fun `operators read one member's ledger newest first by cursor and type, never under another member (02 6_3_1)`() {
        val user = UuidV7.next().toString()
        val accountId = account(user, "DOMESTIC")["accountId"].asString()
        hours.answer = true
        api.call("POST", "/internal/v1/broker/orders", user, api.order(UuidV7.next().toString(), accountId, "BUY", "LIMIT", "10", "10000"))
        val operator = UuidV7.next().toString()
        fun ledger(query: String, caller: String = "admin-server") =
            api.call("GET", "/internal/v1/broker/admin/accounts/$accountId/ledger?$query", operator, caller = caller)
        fun types(answer: VirtualApi.Answer) = (0 until answer.json["lines"].size()).map { answer.json["lines"][it]["entryType"].asString() }

        val first = ledger("userId=$user&limit=1")
        assertThat(first.status).withFailMessage(first.json.toString()).isEqualTo(200)
        assertThat(types(first)).containsExactly("RESERVE")
        assertThat(first.json["market"].asString()).isEqualTo("DOMESTIC")
        val rest = ledger("userId=$user&limit=1&cursor=${first.json["nextCursor"].asString()}")
        assertThat(types(rest)).containsExactly("OPENING_DEPOSIT")
        assertThat(rest.json["lines"][0]["cashAfter"].asString()).isEqualTo("10000000")
        assertThat(rest.json["nextCursor"].isNull).isTrue()
        assertThat(types(ledger("userId=$user&type=OPENING_DEPOSIT,FEE"))).containsExactly("OPENING_DEPOSIT")
        // Another member's ID with this account: as if the account did not exist. Only admin-server may read.
        assertThat(ledger("userId=${UuidV7.next()}").json["code"].asString()).isEqualTo("ACCOUNT_NOT_FOUND")
        assertThat(ledger("userId=$user", caller = "account-server").status).isEqualTo(403)
        assertThat(ledger("userId=$user&type=MOON").json["code"].asString()).isEqualTo("TYPE_INVALID")
    }
}
