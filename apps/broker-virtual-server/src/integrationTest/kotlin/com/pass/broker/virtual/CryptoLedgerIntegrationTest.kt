package com.pass.broker.virtual

import com.pass.broker.virtual.application.FillEngine
import com.pass.broker.virtual.domain.TradePrice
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
 * 19-d 코인 가상 매매 on real MySQL (V7 columns): the coin account (C-1), the three orders (C-2), Upbit fills only (C-4),
 * 0.05% fees kept to 8 decimals (C-5, C-6), the 5,000원 minimum, no session and no day-end cancel (C-3).
 * The session check stays ON here: coins must trade while the stock markets are closed.
 */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "pass.broker-virtual.require-regular-session=true",
    "pass.broker-virtual.day-end.interval=1h",
])
class CryptoLedgerIntegrationTest {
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
    @Autowired lateinit var engine: FillEngine
    @Autowired lateinit var dayEnd: com.pass.broker.virtual.application.DayEndCancel
    private val api = VirtualApi({ port }, secret)

    private fun coinAccount(user: String): String =
        api.call("GET", "/internal/v1/broker/accounts", user, caller = "account-server").json["accounts"]
            .first { it["market"].asString() == "CRYPTO" }.also { assertThat(it["environment"].asString()).isEqualTo("crypto-virtual") }["accountId"].asString()
    private fun place(user: String, order: Map<String, Any?>) = api.call("POST", "/internal/v1/broker/orders", user, order)
    private fun trade(price: String, source: String = "UPBIT") =
        engine.onTrades(listOf(TradePrice("CRYPTO", "KRW-BTC", BigDecimal(price), Instant.now(), UuidV7.next().toString(), false, source)))
    private fun decimal(sql: String, vararg args: Any): BigDecimal = jdbc.queryForObject(sql, BigDecimal::class.java, *args) ?: BigDecimal.ZERO
    private fun status(orderId: String) = jdbc.queryForObject("SELECT status FROM virtual_order WHERE order_id = ?", String::class.java, orderId)

    @Test
    fun `limit buy, market buy by amount and market sell move cash, fees and the average to 8 decimals`() {
        val user = UuidV7.next().toString()
        val account = coinAccount(user)
        assertThat(decimal("SELECT total FROM cash_balance WHERE account_id = ?", account)).isEqualByComparingTo("10000000")

        // Bithumb prices never fill (C-4); an Upbit price does.
        trade("63300000", "BITHUMB")
        val limit = UuidV7.next().toString()
        assertThat(place(user, api.coin(limit, account, "BUY", "LIMIT", "0.001", "63300000")).json["outcome"].asString()).isEqualTo("ACCEPTED")
        // 63,300원 + 수수료 31.65원을 잡아 둔다
        assertThat(decimal("SELECT reserved FROM cash_balance WHERE account_id = ?", account)).isEqualByComparingTo("63331.65")
        trade("63300000", "BITHUMB")
        assertThat(status(limit)).isEqualTo("ACCEPTED")
        trade("63250000")
        assertThat(status(limit)).isEqualTo("FILLED")

        // Market buy of 10,000원 at 63,200,000: 0.00015822 BTC, 9,999.50400000원 + fee 4.99975200원; the rest stays.
        val amount = UuidV7.next().toString()
        assertThat(place(user, api.coin(amount, account, "BUY", "MARKET", "0", amount = "10000")).json["outcome"].asString()).isEqualTo("ACCEPTED")
        trade("63200000")
        assertThat(status(amount)).isEqualTo("FILLED")
        assertThat(decimal("SELECT quantity FROM virtual_order WHERE order_id = ?", amount)).isEqualByComparingTo("0.00015822")
        assertThat(decimal("SELECT fee FROM virtual_fill WHERE order_id = ?", amount)).isEqualByComparingTo("4.99975200")

        // 0.001 + 0.00015822 BTC, average (63,300 + 9,999.504) ÷ 0.00115822 = 63,286,197.79...
        assertThat(decimal("SELECT quantity FROM position WHERE account_id = ?", account)).isEqualByComparingTo("0.00115822")
        assertThat(decimal("SELECT average_price FROM position WHERE account_id = ?", account).scale()).isEqualTo(8)

        // Under 5,000원 is refused; a market sell of 0.001 at 64,000,000 receives 64,000원 − 32원.
        val small = place(user, api.coin(UuidV7.next().toString(), account, "BUY", "MARKET", "0", amount = "4999")).json
        assertThat(small["brokerCode"].asString()).isEqualTo("ORDER_AMOUNT_TOO_SMALL")
        val sell = UuidV7.next().toString()
        assertThat(place(user, api.coin(sell, account, "SELL", "MARKET", "0.001")).json["outcome"].asString()).isEqualTo("ACCEPTED")
        trade("64000000")
        assertThat(status(sell)).isEqualTo("FILLED")
        val expected = BigDecimal("10000000") - BigDecimal("63300") - BigDecimal("31.65") - BigDecimal("9999.504") - BigDecimal("4.999752") +
            BigDecimal("64000") - BigDecimal("32")
        assertThat(decimal("SELECT total FROM cash_balance WHERE account_id = ?", account)).isEqualByComparingTo(expected)
        assertThat(decimal("SELECT reserved FROM cash_balance WHERE account_id = ?", account)).isEqualByComparingTo("0")
        assertThat(decimal("SELECT SUM(cash_delta) FROM ledger_entry WHERE account_id = ?", account)).isEqualByComparingTo(expected)
        assertThat(decimal("SELECT quantity FROM position WHERE account_id = ?", account)).isEqualByComparingTo("0.00015822")
    }

    @Test
    fun `a resting coin order survives the day-end run, existing users get the coin account once`() {
        val user = UuidV7.next().toString()
        val account = coinAccount(user)
        val resting = UuidV7.next().toString()
        assertThat(place(user, api.coin(resting, account, "BUY", "LIMIT", "0.001", "50000000")).json["outcome"].asString()).isEqualTo("ACCEPTED")
        assertThat(dayEnd.run(com.pass.core.Market.CRYPTO)).isEqualTo(0)
        assertThat(status(resting)).isEqualTo("ACCEPTED")
        // A user who had only stock accounts (before 19-d) gets the coin account on the next read, once.
        val old = UuidV7.next().toString()
        coinAccount(old)
        jdbc.update("DELETE FROM cash_balance WHERE account_id IN (SELECT account_id FROM virtual_account WHERE user_id = ? AND market = 'CRYPTO')", old)
        jdbc.update("DELETE FROM virtual_account WHERE user_id = ? AND market = 'CRYPTO'", old)
        coinAccount(old)
        coinAccount(old)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM virtual_account WHERE user_id = ? AND market = 'CRYPTO'", Int::class.java, old)).isEqualTo(1)
    }
}
