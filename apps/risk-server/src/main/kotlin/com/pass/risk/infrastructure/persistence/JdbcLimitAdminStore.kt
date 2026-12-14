package com.pass.risk.infrastructure.persistence

import com.pass.core.UuidV7
import com.pass.risk.application.port.LimitAdminStore
import com.pass.risk.domain.LimitOverride
import com.pass.support.persistence.PersistenceClock
import java.math.BigDecimal
import java.sql.ResultSet
import java.sql.Timestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

/** `risk_limit` and `risk_limit_history` for operators (02 6.3). Plain JDBC like [JdbcLimitOverrides], which checks read. */
@Repository
class JdbcLimitAdminStore(private val jdbc: JdbcClient) : LimitAdminStore {
    override fun all(): List<LimitOverride> =
        jdbc.sql("SELECT $COLUMNS FROM risk_limit ORDER BY scope, limit_key").query { rs, _ -> row(rs) }.list()

    override fun lock(scope: String, key: String): LimitOverride? =
        jdbc.sql("SELECT $COLUMNS FROM risk_limit WHERE scope = :scope AND limit_key = :key FOR UPDATE")
            .param("scope", scope).param("key", key).query { rs, _ -> row(rs) }.optional().orElse(null)

    override fun write(scope: String, key: String, value: BigDecimal, enabled: Boolean) {
        val now = Timestamp.from(PersistenceClock.now())
        val updated = jdbc.sql(
            """
            UPDATE risk_limit SET limit_value = :value, enabled = :enabled, version = version + 1, updated_at = :now
            WHERE scope = :scope AND limit_key = :key
            """.trimIndent(),
        ).param("value", value).param("enabled", enabled).param("now", now).param("scope", scope).param("key", key).update()
        if (updated > 0) return
        jdbc.sql(
            """
            INSERT INTO risk_limit (id, scope, limit_key, limit_value, currency, enabled, version, created_at, updated_at)
            VALUES (:id, :scope, :key, :value, NULL, :enabled, 0, :now, :now)
            """.trimIndent(),
        ).param("id", UuidV7.next().toString()).param("scope", scope).param("key", key).param("value", value)
            .param("enabled", enabled).param("now", now).update()
    }

    override fun history(scope: String, key: String, before: BigDecimal?, after: BigDecimal?, changedBy: String, reason: String, traceId: String?) {
        val now = Timestamp.from(PersistenceClock.now())
        jdbc.sql(
            """
            INSERT INTO risk_limit_history (id, scope, limit_key, before_value, after_value, changed_by, reason, trace_id, created_at, updated_at)
            VALUES (:id, :scope, :key, :before, :after, :by, :reason, :trace, :now, :now)
            """.trimIndent(),
        ).param("id", UuidV7.next().toString()).param("scope", scope).param("key", key).param("before", before).param("after", after)
            .param("by", changedBy).param("reason", reason).param("trace", traceId).param("now", now).update()
    }

    private fun row(rs: ResultSet) = LimitOverride(rs.getString(1), rs.getString(2), rs.getBigDecimal(3), rs.getBoolean(4), rs.getLong(5),
        rs.getTimestamp(6).toInstant())

    private companion object {
        const val COLUMNS = "scope, limit_key, limit_value, enabled, version, updated_at"
    }
}
