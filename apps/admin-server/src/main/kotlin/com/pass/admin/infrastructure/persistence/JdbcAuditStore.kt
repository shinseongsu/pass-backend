package com.pass.admin.infrastructure.persistence

import com.pass.admin.application.port.AuditStore
import com.pass.admin.domain.AuditChain
import com.pass.admin.domain.AuditLine
import com.pass.admin.domain.AuditPhase
import com.pass.admin.domain.AuditResult
import com.pass.admin.domain.ChainedLine
import com.pass.support.persistence.PersistenceClock
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

/**
 * `admin_audit_log` with plain JDBC (02 4.2). [append] locks `audit_chain_head` first, so lines are added one at a time
 * in chain order even with two writers. The app account has no UPDATE right in practice: triggers refuse it.
 */
@Repository
class JdbcAuditStore(private val jdbc: JdbcClient, private val mapper: JsonMapper) : AuditStore {
    override fun append(line: AuditLine): ChainedLine {
        val (lastId, lastHash) = jdbc.sql("SELECT last_id, last_hash FROM audit_chain_head WHERE id = 1 FOR UPDATE")
            .query { rs, _ -> rs.getLong(1) to rs.getString(2) }.single()
        val id = lastId + 1
        val chained = ChainedLine(id, line, lastHash, AuditChain.hash(id, lastHash, line))
        val now = Timestamp.from(PersistenceClock.now())
        jdbc.sql(
            """
            INSERT INTO admin_audit_log (id, operation_id, phase, action, actor_operator_id, target_server, target_type, target_id,
              environment, reason, request_json, after_json, result, error_code, step_up, client_ip_masked, trace_id, prev_hash,
              row_hash, occurred_at, created_at, updated_at)
            VALUES (:id, :operation, :phase, :action, :actor, :server, :type, :targetId, :environment, :reason, :request, :after,
              :result, :error, :stepUp, :ip, :trace, :prev, :hash, :occurred, :now, :now)
            """.trimIndent(),
        ).param("id", id).param("operation", line.operationId).param("phase", line.phase.name).param("action", line.action)
            .param("actor", line.actorOperatorId).param("server", line.targetServer).param("type", line.targetType)
            .param("targetId", line.targetId).param("environment", line.environment).param("reason", line.reason)
            .param("request", line.request?.let(mapper::writeValueAsString)).param("after", line.after?.let(mapper::writeValueAsString))
            .param("result", line.result.name).param("error", line.errorCode).param("stepUp", line.stepUp).param("ip", line.clientIpMasked)
            .param("trace", line.traceId).param("prev", lastHash).param("hash", chained.rowHash)
            .param("occurred", Timestamp.from(line.occurredAt)).param("now", now).update()
        jdbc.sql("UPDATE audit_chain_head SET last_id = :id, last_hash = :hash, updated_at = :now WHERE id = 1")
            .param("id", id).param("hash", chained.rowHash).param("now", now).update()
        return chained
    }

    override fun recent(from: Instant?, to: Instant?, action: String?, limit: Int): List<ChainedLine> =
        jdbc.sql(
            """
            SELECT $COLUMNS FROM admin_audit_log
            WHERE (:from IS NULL OR occurred_at >= :from) AND (:to IS NULL OR occurred_at < :to) AND (:action IS NULL OR action = :action)
            ORDER BY id DESC LIMIT :limit
            """.trimIndent(),
        ).param("from", from?.let(Timestamp::from)).param("to", to?.let(Timestamp::from)).param("action", action).param("limit", limit)
            .query { rs, _ -> row(rs) }.list()

    override fun inOrder(): Sequence<ChainedLine> = sequence {
        var after = 0L
        while (true) {
            val page = jdbc.sql("SELECT $COLUMNS FROM admin_audit_log WHERE id > :after ORDER BY id LIMIT $PAGE").param("after", after)
                .query { rs, _ -> row(rs) }.list()
            yieldAll(page)
            if (page.size < PAGE) break
            after = page.last().id
        }
    }

    override fun head(): Pair<Long, String> =
        jdbc.sql("SELECT last_id, last_hash FROM audit_chain_head WHERE id = 1").query { rs, _ -> rs.getLong(1) to rs.getString(2) }.single()

    override fun incomplete(before: Instant): Long = jdbc.sql(
        """
        SELECT COUNT(*) FROM admin_audit_log r WHERE r.phase = 'REQUESTED' AND r.occurred_at < :before
          AND NOT EXISTS (SELECT 1 FROM admin_audit_log c WHERE c.operation_id = r.operation_id AND c.phase = 'COMPLETED')
        """.trimIndent(),
    ).param("before", Timestamp.from(before)).query(Long::class.java).single()

    @Suppress("UNCHECKED_CAST")
    private fun json(text: String?): Map<String, String>? = text?.let { mapper.readValue(it, Map::class.java) as Map<String, String> }

    private fun row(rs: ResultSet): ChainedLine = ChainedLine(
        rs.getLong("id"),
        AuditLine(rs.getString("operation_id"), AuditPhase.valueOf(rs.getString("phase")), rs.getString("action"),
            rs.getString("target_server"), rs.getString("target_type"),
            rs.getString("actor_operator_id"), rs.getString("target_id"), rs.getString("environment"), rs.getString("reason"),
            json(rs.getString("request_json")), json(rs.getString("after_json")), AuditResult.valueOf(rs.getString("result")),
            rs.getString("error_code"), rs.getString("step_up"), rs.getString("client_ip_masked"), rs.getString("trace_id"),
            rs.getTimestamp("occurred_at").toInstant()),
        rs.getString("prev_hash"), rs.getString("row_hash"),
    )

    private companion object {
        const val PAGE = 500
        const val COLUMNS = "id, operation_id, phase, action, target_server, target_type, actor_operator_id, target_id, environment, reason, request_json, after_json, " +
            "result, error_code, step_up, client_ip_masked, trace_id, prev_hash, row_hash, occurred_at"
    }
}
