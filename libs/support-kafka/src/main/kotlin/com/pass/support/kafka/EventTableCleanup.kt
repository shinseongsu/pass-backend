package com.pass.support.kafka

import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import com.pass.support.logging.field
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.SmartLifecycle
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.scheduling.support.CronExpression

/**
 * `pass.kafka.cleanup.*` (01 4.4, 아키텍처 J-4). [tables] names which of `outbox` and `processed_event` this server owns;
 * empty = no cleanup (servers without these tables, account on Vitess which has its own job).
 * [outboxKeep] is 14 days, longer than 01 4.4's 7: a server cannot see Debezium Connect's lag, and the binlog keeps 7 days,
 * so a connector stopped that long still finds its rows to re-publish by hand (01 10장).
 */
@ConfigurationProperties("pass.kafka.cleanup")
data class EventTableCleanupProperties(
    val tables: List<String> = emptyList(),
    val outboxKeep: Duration = Duration.ofDays(14),
    val processedEventKeep: Duration = Duration.ofDays(35),
    val batch: Int = 1_000,
    /** Daily, Seoul time; account's own processed_event job runs at 04:30. */
    val cron: String = "0 40 4 * * *",
    val zone: String = "Asia/Seoul",
)

/**
 * Deletes old `outbox` and `processed_event` rows once a day in batches (`DELETE ... ORDER BY created_at LIMIT n`), so one
 * run never holds a long lock. Runs on its own virtual thread: servers need no `@EnableScheduling`. Debezium's outbox router
 * ignores deletes, so nothing is sent for them. Times are UTC (support-persistence JDBC default).
 */
class EventTableCleanup(private val jdbc: JdbcClient, private val settings: EventTableCleanupProperties, private val clock: Clock) : SmartLifecycle {
    private val log = LoggerFactory.getLogger("kafka.cleanup")
    private var executor: ScheduledExecutorService? = null

    /** Deleted row count per table. */
    fun runOnce(): Map<String, Int> = settings.tables.associateWith { table ->
        val keep = when (table) {
            OUTBOX -> settings.outboxKeep
            PROCESSED_EVENT -> settings.processedEventKeep
            else -> error("unknown cleanup table $table")
        }
        val before = Timestamp.from(clock.instant().minus(keep))
        var total = 0
        var rounds = 0
        while (rounds++ < MAX_ROUNDS) {
            val deleted = jdbc.sql("DELETE FROM $table WHERE created_at < :before ORDER BY created_at LIMIT :n")
                .param("before", before).param("n", settings.batch).update()
            total += deleted
            if (deleted < settings.batch) break
        }
        total
    }

    private fun scheduleNext() {
        val zone = ZoneId.of(settings.zone)
        val now = ZonedDateTime.now(clock.withZone(zone))
        val next = CronExpression.parse(settings.cron).next(now) ?: return
        executor?.schedule({ runLogged(); scheduleNext() }, Duration.between(now, next).toMillis(), TimeUnit.MILLISECONDS)
    }

    private fun runLogged() {
        try {
            val deleted = runOnce()
            log.atInfo().field("event", "kafka.cleanup.done").field("result", "ok")
                .field("deleted", deleted.toString()).log("kafka.cleanup.done")
        } catch (failure: RuntimeException) {
            log.atWarn().field("event", "kafka.cleanup.failed").field("result", "failed")
                .field("errorClass", failure.javaClass.simpleName).log("kafka.cleanup.failed")
        }
    }

    override fun start() {
        require(settings.tables.all { it == OUTBOX || it == PROCESSED_EVENT }) { "pass.kafka.cleanup.tables: outbox, processed_event only" }
        executor = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("event-table-cleanup").factory())
        scheduleNext()
    }

    override fun stop() {
        executor?.shutdownNow()
        executor = null
    }

    override fun isRunning() = executor != null

    companion object {
        const val OUTBOX = "outbox"
        const val PROCESSED_EVENT = "processed_event"
        /** At most this many batches per table per run (1,000 × 1,000 rows); the rest waits for the next day. */
        private const val MAX_ROUNDS = 1_000
    }
}
