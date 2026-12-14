package com.pass.strategy

import com.pass.core.Market
import com.pass.core.UuidV7
import com.pass.strategy.application.port.AccountTerms
import com.pass.strategy.application.port.BarSeries
import com.pass.strategy.application.port.HistoricalBars
import com.pass.strategy.application.port.InstrumentTypes
import com.pass.strategy.domain.backtest.BacktestBar
import com.pass.strategy.domain.backtest.BacktestTerms
import com.pass.strategy.infrastructure.BacktestJobs
import java.math.BigDecimal
import java.nio.file.Path
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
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
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** Fake market bars (two days, as in BacktestEngineTests), broker-virtual terms (B3·B5) and instrument types. */
class BacktestFakes : HistoricalBars, AccountTerms, InstrumentTypes {
    val asked = CopyOnWriteArrayList<String>()
    @Volatile var gate: CountDownLatch? = null
    private fun bar(day: LocalDate, open: Int, high: Int, low: Int, close: Int) =
        BacktestBar(day.atStartOfDay().toInstant(ZoneOffset.UTC), day, BigDecimal(open), BigDecimal(high), BigDecimal(low), BigDecimal(close))
    override fun bars(userId: String, market: Market, symbol: String, interval: String, from: LocalDate, to: LocalDate): BarSeries {
        asked += "$userId:$symbol:$interval:$from:$to"
        gate?.await()
        return BarSeries("KIS", "한국투자증권 모의투자", "OWNER_ONLY", "KRW",
            listOf(bar(from, 70000, 70500, 68500, 69000), bar(from.plusDays(1), 71000, 72500, 70800, 72000)))
    }
    override fun terms(market: Market, type: String?) =
        BacktestTerms(BigDecimal("10000000"), BigDecimal("0.000140527"), if (type == "ETF") BigDecimal.ZERO else BigDecimal("0.002"), BigDecimal("0.05"), null)
    override fun typeOf(exchange: String, symbol: String) = "STOCK"
}

/** 07 A15 통합 on real MySQL: 202 → DONE with the hand-checked numbers, owner only, one open run, a daily cap, restart. */
@Testcontainers
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = [
    "pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "spring.kafka.bootstrap-servers=127.0.0.1:1",
    "pass.strategy.temporal.enabled=false", "pass.strategy.backtest.max-per-user-day=3", "pass.strategy.backtest.keep-per-user=3",
])
class BacktestIntegrationTest {
    companion object {
        private val secret = ByteArray(32) { 9 }
        val fakes = BacktestFakes()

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
        @Bean @Primary fun backtestFakes(): BacktestFakes = fakes
    }

    @LocalServerPort var port = 0
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var jobs: BacktestJobs
    private val api = SignedApi({ port }, secret)
    private fun id() = UuidV7.next().toString()
    private val draft = mapOf("kind" to "REGULAR_BUY", "environment" to "kr-virtual", "symbol" to "005930",
        "params" to mapOf("amount" to "1000000", "cycle" to "DAILY"), "from" to "2026-12-07", "to" to "2026-12-08")

    private fun done(user: String, id: String): SignedApi.Answer {
        val deadline = System.currentTimeMillis() + 10_000
        while (true) {
            val answer = api.call("GET", "/api/v1/strategies/backtests/$id", user)
            if (answer.json["status"].asString() in setOf("DONE", "FAILED")) return answer
            check(System.currentTimeMillis() < deadline) { "backtest not finished in 10 s" }
            Thread.sleep(50)
        }
    }

    @Test
    fun `a draft regular buy runs to the hand-checked result, seen by its owner only, and the daily cap holds`() {
        val user = id()
        val started = api.call("POST", "/api/v1/strategies/backtests", user, draft)
        assertThat(started.status).isEqualTo(202)
        val result = done(user, started.json["id"].asString()).json["result"]
        assertThat(result["finalValue"].asString()).isEqualTo("10041724")
        assertThat(result["returnRate"].asString()).isEqualTo("0.42")
        assertThat(result["maxDrawdownRate"].asString()).isEqualTo("0.14")
        assertThat(result["totalFee"].asString()).isEqualTo("276")
        assertThat(result["visibility"].asString() to result["source"].asString()).isEqualTo("OWNER_ONLY" to "KIS")
        assertThat(result["orders"].size()).isEqualTo(2)
        assertThat(fakes.asked.last()).isEqualTo("$user:005930:1d:2026-12-07:2026-12-08")
        assertThat(api.call("GET", "/api/v1/strategies/backtests/${started.json["id"].asString()}", id()).status).isEqualTo(404)
        val list = api.call("GET", "/api/v1/strategies/backtests", user).json["backtests"]
        assertThat(list[0]["summary"]["returnRate"].asString()).isEqualTo("0.42")
        assertThat(list[0]["result"].isNull).isTrue()
        repeat(2) { done(user, api.call("POST", "/api/v1/strategies/backtests", user, draft).json["id"].asString()) }
        assertThat(api.call("POST", "/api/v1/strategies/backtests", user, draft).json["code"].asString()).isEqualTo("BACKTEST_DAILY_LIMIT")
    }

    @Test
    fun `one open run per user, bad ranges and somebody else's strategy are refused, and a restart fails open runs`() {
        val user = id()
        fakes.gate = CountDownLatch(1)
        try {
            val first = api.call("POST", "/api/v1/strategies/backtests", user, draft).json["id"].asString()
            assertThat(api.call("POST", "/api/v1/strategies/backtests", user, draft).json["code"].asString()).isEqualTo("BACKTEST_RUNNING")
            fakes.gate!!.countDown()
            assertThat(done(user, first).json["status"].asString()).isEqualTo("DONE")
        } finally {
            fakes.gate = null
        }
        assertThat(api.call("POST", "/api/v1/strategies/backtests", user, draft + ("interval" to "1m")).json["code"].asString()).isEqualTo("INVALID_BACKTEST")
        assertThat(api.call("POST", "/api/v1/strategies/backtests", user, draft + ("from" to "2025-01-01")).json["code"].asString()).isEqualTo("INVALID_BACKTEST")
        val other = api.call("POST", "/api/v1/strategies", id(), draft + ("name" to "남의 것")).json["id"].asString()
        assertThat(api.call("POST", "/api/v1/strategies/backtests", user, mapOf("strategyId" to other)).status).isEqualTo(404)
        val stuck = id()
        jdbc.update("INSERT INTO backtest (id, user_id, kind, market, exchange, symbol, params, bar_interval, from_date, to_date, status, " +
            "created_at, updated_at) VALUES (?, ?, 'RULE', 'DOMESTIC', 'KRX', '005930', '{}', '1d', '2026-12-01', '2026-12-08', 'RUNNING', NOW(6), NOW(6))", stuck, user)
        jobs.interrupted()
        assertThat(jdbc.queryForObject("SELECT error_code FROM backtest WHERE id = ?", String::class.java, stuck)).isEqualTo("INTERRUPTED")
        assertThat(api.call("GET", "/api/v1/strategies/backtests", user, caller = "trade-server").status).isEqualTo(403)
    }
}
