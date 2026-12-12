package com.pass.support.persistence

import com.pass.core.UuidV7
import com.pass.support.persistence.sample.QSampleBalance
import com.pass.support.persistence.sample.SampleBalance
import com.pass.support.persistence.sample.SampleBalanceRepository
import com.pass.support.persistence.sample.SamplePersistenceApplication
import com.querydsl.jpa.impl.JPAQueryFactory
import java.math.BigDecimal
import java.nio.file.Path
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.JdbcTemplate
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

// Proves the shared stack on the same MySQL version as infra/docker-compose.yml:
// Flyway creates the schema, Hibernate only validates it, QueryDSL (KSP-generated Q class) queries it.
@Testcontainers
@SpringBootTest(classes = [SamplePersistenceApplication::class], properties = ["pass.env.enabled=false"])
class PersistenceStackIntegrationTest {
    companion object {
        // A developer's Mac runs in KST; CI may run in UTC. Force a non-UTC zone so the UTC tests below mean something.
        init {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Asia/Seoul"))
        }

        @Container
        @ServiceConnection
        @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withCopyFileToContainer(
            // Same server settings as infra/docker-compose.yml (UTC, utf8mb4_0900_bin, ROW binlog).
            MountableFile.forHostPath(Path.of(System.getProperty("pass.root-dir"), "infra/mysql/my.cnf")),
            "/etc/mysql/conf.d/pass.cnf",
        )
    }

    @Autowired lateinit var repository: SampleBalanceRepository
    @Autowired lateinit var queries: JPAQueryFactory
    @Autowired lateinit var jdbc: JdbcTemplate

    private fun balance(owner: String, total: String, reserved: String = "0") =
        SampleBalance(UuidV7.next().toString(), owner, total.toBigDecimal(), reserved.toBigDecimal())

    @Test
    fun `flyway schema, entity validation, audit times and QueryDSL work together`() {
        val owner = UuidV7.next().toString()
        val saved = repository.save(balance(owner, "1000.5"))
        repository.save(balance(owner, "20"))
        repository.save(balance(UuidV7.next().toString(), "999"))

        val q = QSampleBalance.sampleBalance
        // QueryDSL 7 (OpenFeign) names the SQL SUM aggregate `sumAggregate()`.
        val sum = queries.select(q.total.sumAggregate()).from(q).where(q.ownerId.eq(owner)).fetchOne()
        assertEquals(0, BigDecimal("1020.5").compareTo(sum))

        val stored = repository.findById(saved.accountId).orElseThrow()
        assertEquals(stored.createdAt, stored.createdAt.truncatedTo(ChronoUnit.MICROS))
        assertEquals("+00:00", jdbc.queryForObject("SELECT @@global.time_zone", String::class.java))
        assertEquals("utf8mb4_0900_bin", jdbc.queryForObject("SELECT @@collation_server", String::class.java))
        assertTrue(jdbc.queryForList("SELECT version FROM flyway_schema_history", Int::class.java).contains(1))
    }

    @Test
    fun `times are written to the column as UTC whatever the JVM time zone is`() {
        val instant = Instant.parse("2026-12-07T15:30:00.123456Z")
        PersistenceClock.clock = Clock.fixed(instant, ZoneId.of("Asia/Seoul"))
        try {
            val saved = repository.saveAndFlush(balance(UuidV7.next().toString(), "1"))
            val raw = jdbc.queryForObject("SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') FROM sample_balance WHERE account_id = ?",
                String::class.java, saved.accountId)
            assertEquals("2026-12-07 15:30:00.123456", raw)
        } finally {
            PersistenceClock.clock = Clock.systemUTC()
        }
    }

    @Test
    fun `the database itself refuses a reservation larger than the balance`() {
        assertThrows<DataIntegrityViolationException> { repository.saveAndFlush(balance(UuidV7.next().toString(), "10", "11")) }
    }

    @Test
    fun `plain JDBC writes and reads times as UTC like JPA, so the two agree on one column (2026-12-10)`() {
        val instant = Instant.parse("2026-12-10T00:30:00.654321Z")
        val id = UuidV7.next().toString()
        jdbc.update("INSERT INTO sample_balance (account_id, owner_id, total, reserved, created_at, updated_at) VALUES (?, ?, 1, 0, ?, ?)",
            id, id, java.sql.Timestamp.from(instant), java.sql.Timestamp.from(instant))
        val raw = jdbc.queryForObject("SELECT DATE_FORMAT(created_at, '%Y-%m-%d %H:%i:%s.%f') FROM sample_balance WHERE account_id = ?",
            String::class.java, id)
        assertEquals("2026-12-10 00:30:00.654321", raw)
        assertEquals(instant, repository.findById(id).orElseThrow().createdAt)
        assertEquals(instant, jdbc.queryForObject("SELECT created_at FROM sample_balance WHERE account_id = ?", java.sql.Timestamp::class.java, id)!!.toInstant())
    }
}
