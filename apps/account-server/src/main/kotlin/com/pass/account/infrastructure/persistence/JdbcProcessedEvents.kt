package com.pass.account.infrastructure.persistence

import com.pass.account.application.port.ConsumedEvent
import com.pass.account.application.port.ProcessedEvents
import com.pass.support.persistence.PersistenceClock
import java.sql.Timestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

/** `processed_event` with `INSERT IGNORE` (01 4.4), on the user's shard. */
@Repository
class JdbcProcessedEvents(private val jdbc: JdbcClient) : ProcessedEvents {
    override fun firstTime(userId: String, group: String, event: ConsumedEvent): Boolean {
        val now = Timestamp.from(PersistenceClock.now())
        return jdbc.sql(
            """
            INSERT IGNORE INTO processed_event (user_id, consumer_group, event_id, event_type, topic, partition_no, offset_no,
              aggregate_id, aggregate_version, created_at, updated_at)
            VALUES (:u, :group, :eventId, :type, :topic, :partition, :offset, :aggregateId, :version, :now, :now)
            """.trimIndent(),
        ).param("u", userId).param("group", group).param("eventId", event.eventId).param("type", event.eventType)
            .param("topic", event.topic).param("partition", event.partition).param("offset", event.offset)
            .param("aggregateId", event.aggregateId.take(64)).param("version", event.aggregateVersion).param("now", now).update() == 1
    }
}
