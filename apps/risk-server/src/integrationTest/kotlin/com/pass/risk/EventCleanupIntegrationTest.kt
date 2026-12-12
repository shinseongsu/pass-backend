package com.pass.risk

import com.pass.core.UuidV7
import com.pass.support.kafka.EventTableCleanup
import java.nio.file.Path
import java.util.Base64
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.testcontainers.service.connection.ServiceConnection
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.testcontainers.containers.GenericContainer
import org.testcontainers.junit.jupiter.Container
import org.testcontainers.junit.jupiter.Testcontainers
import org.testcontainers.mysql.MySQLContainer
import org.testcontainers.utility.MountableFile

/** 01 4.4·아키텍처 J-4 on real MySQL: the shared daily cleanup that risk (like trade, broker-virtual, auth, instrument) turns on. */
@Testcontainers
@ActiveProfiles("test")
@SpringBootTest(properties = ["pass.env.enabled=false", "spring.kafka.listener.auto-startup=false", "spring.data.redis.username=",
    "spring.data.redis.password=", "pass.kafka.cleanup.batch=2"])
class EventCleanupIntegrationTest {
    companion object {
        private val root = Path.of(System.getProperty("pass.root-dir"))

        @Container @ServiceConnection @JvmStatic
        val mysql: MySQLContainer = MySQLContainer("mysql:9.7.4").withDatabaseName("risk")
            .withCopyFileToContainer(MountableFile.forHostPath(root.resolve("infra/mysql/my.cnf")), "/etc/mysql/conf.d/pass.cnf")

        @Container @ServiceConnection(name = "redis") @JvmStatic
        val redis: GenericContainer<*> = GenericContainer("redis:8.12.1").withExposedPorts(6379)

        @DynamicPropertySource @JvmStatic
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("pass.internal-api.secret") { Base64.getEncoder().encodeToString(ByteArray(32) { 7 }) }
        }
    }

    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var cleanup: EventTableCleanup

    private fun outbox(daysAgo: Long) = jdbc.update(
        "INSERT INTO outbox (id, aggregate_type, aggregate_id, topic, type, payload, created_at, updated_at) " +
            "VALUES (?, 'T', 'a', 'risk.alert', 't', '{}', UTC_TIMESTAMP(6) - INTERVAL ? DAY, UTC_TIMESTAMP(6))", UuidV7.next().toString(), daysAgo)

    private fun processed(daysAgo: Long) = jdbc.update(
        "INSERT INTO processed_event (consumer_group, event_id, event_type, topic, partition_no, offset_no, aggregate_id, " +
            "aggregate_version, created_at, updated_at) VALUES ('g', ?, 't', 'x', 0, 0, 'a', 0, UTC_TIMESTAMP(6) - INTERVAL ? DAY, " +
            "UTC_TIMESTAMP(6))", UuidV7.next().toString(), daysAgo)

    @Test
    fun `outbox rows past 14 days and processed events past 35 days go in batches, newer rows stay`() {
        repeat(5) { outbox(15) }
        outbox(13)
        repeat(3) { processed(36) }
        processed(34)
        // Batch 2: five old outbox rows take three rounds in one run.
        assertThat(cleanup.runOnce()).isEqualTo(mapOf("outbox" to 5, "processed_event" to 3))
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM outbox", Int::class.java)).isEqualTo(1)
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM processed_event", Int::class.java)).isEqualTo(1)
        assertThat(cleanup.runOnce()).isEqualTo(mapOf("outbox" to 0, "processed_event" to 0))
        assertThat(cleanup.isRunning).isTrue()
    }
}
