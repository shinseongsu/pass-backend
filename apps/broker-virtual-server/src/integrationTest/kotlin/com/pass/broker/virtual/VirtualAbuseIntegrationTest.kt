package com.pass.broker.virtual

import com.pass.core.UuidV7
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.Callable
import java.util.concurrent.Executors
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
 * 보안 점검 2026-12-09 4회차 (S-15, S-16): the same user opening the screen twice at once must not get two sets of
 * accounts (two opening deposits), and an order with an enormous exponent must be refused before any arithmetic.
 */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.broker-virtual.require-regular-session=false",
])
class VirtualAbuseIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))
        private val secret = ByteArray(32) { 9 }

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
    private val api = VirtualApi({ port }, secret)

    private fun accounts(user: String) = api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server")

    @Test
    fun `the first look from many tabs at once opens one account per market`() {
        repeat(5) {
            val user = UuidV7.next().toString()
            val pool = Executors.newFixedThreadPool(8)
            val answers = pool.invokeAll((1..8).map { Callable { accounts(user) } }).map { it.get() }
            pool.shutdown()
            assertThat(answers.map { it.status }).containsOnly(200)
            assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM virtual_account WHERE user_id = ?", Int::class.java, user)).isEqualTo(3)
            assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM ledger_entry e JOIN virtual_account a ON a.account_id = e.account_id " +
                    "WHERE a.user_id = ? AND e.entry_type = 'OPENING_DEPOSIT'", Int::class.java, user)).isEqualTo(3)
            assertThat(answers.map { it.json["accounts"].size() }).containsOnly(3)
        }
    }

    @Test
    fun `an enormous quantity or price is refused at once, not computed`() {
        val user = UuidV7.next().toString()
        val account = accounts(user).json["accounts"].first { it["market"].asString() == "DOMESTIC" }["accountId"].asString()
        val cases = listOf(
            api.order(UuidV7.next().toString(), account, "SELL", "LIMIT", "1E+30000000", "1000"),
            api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "1E+30000000"),
            api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "1", "12345678901234567"),
            api.order(UuidV7.next().toString(), account, "SELL", "LIMIT", "12345678901234567", "1000"),
        )
        for (order in cases) {
            val started = System.nanoTime()
            val answer = api.call("POST", "/internal/v1/broker/orders", user, order)
            assertThat(answer.status).withFailMessage("${order["quantity"]} x ${order["price"]} → ${answer.status} ${answer.json}").isEqualTo(400)
            assertThat(answer.json["code"].asString()).isEqualTo("INVALID_REQUEST")
            assertThat((System.nanoTime() - started) / 1_000_000).isLessThan(1_000)
        }
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM virtual_order WHERE account_id = ?", Int::class.java, account)).isEqualTo(0)
        val largest = api.order(UuidV7.next().toString(), account, "BUY", "LIMIT", "9999999999999999", "1")
        assertThat(api.call("POST", "/internal/v1/broker/orders", user, largest).json["brokerCode"].asString()).isEqualTo("INSUFFICIENT_CASH")
    }
}
