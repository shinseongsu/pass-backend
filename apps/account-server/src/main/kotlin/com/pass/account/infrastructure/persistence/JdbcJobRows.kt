package com.pass.account.infrastructure.persistence

import com.pass.account.application.port.EodRuns
import com.pass.account.application.port.LedgerPages
import com.pass.account.application.port.ProcessedEventCleanup
import com.pass.account.domain.copy.CopyStatus
import com.pass.account.domain.copy.LedgerCopy
import java.sql.Date
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

/**
 * Rows the scheduled jobs use across users: ledger pages (scatter, in key order), `account_meta.eod_run` (unsharded, one
 * global row per market and day) and the `processed_event` cleanup (multi-shard DELETE with LIMIT, allowed by vtgate 24).
 */
@Repository
class JdbcJobRows(private val jdbc: JdbcClient) : LedgerPages, EodRuns, ProcessedEventCleanup {
    override fun page(market: String, afterUser: String?, afterAccount: String?, limit: Int): List<LedgerCopy> = jdbc.sql(
        """
        SELECT * FROM ledger WHERE market = :m AND close_reason IS NULL AND (:u IS NULL OR user_id > :u OR (user_id = :u AND account_id > :a))
        ORDER BY user_id, account_id LIMIT :limit
        """.trimIndent(),
    ).param("m", market).param("u", afterUser).param("a", afterAccount ?: "").param("limit", limit).query { rs, _ ->
        LedgerCopy(rs.getString("user_id"), rs.getString("account_id"), rs.getString("market"), rs.getString("environment"),
            rs.getString("currency"), CopyStatus.valueOf(rs.getString("status")), rs.getTimestamp("snapshot_at")?.toInstant(),
            rs.getTimestamp("last_event_at")?.toInstant(), rs.getTimestamp("last_reconciled_at")?.toInstant(), rs.getLong("version"))
    }.list()

    override fun status(market: String, date: LocalDate): String? =
        jdbc.sql("SELECT status FROM account_meta.eod_run WHERE market = :m AND trade_date = :d")
            .param("m", market).param("d", Date.valueOf(date)).query(String::class.java).optional().orElse(null)

    override fun claim(market: String, date: LocalDate, now: Instant, abandonedBefore: Instant): Boolean {
        val at = Timestamp.from(now)
        val inserted = jdbc.sql(
            """
            INSERT IGNORE INTO account_meta.eod_run (market, trade_date, status, accounts, failed, created_at, updated_at)
            VALUES (:m, :d, 'RUNNING', 0, 0, :now, :now)
            """.trimIndent(),
        ).param("m", market).param("d", Date.valueOf(date)).param("now", at).update()
        if (inserted == 1) return true
        return jdbc.sql(
            "UPDATE account_meta.eod_run SET updated_at = :now WHERE market = :m AND trade_date = :d AND status = 'RUNNING' AND updated_at < :old",
        ).param("now", at).param("m", market).param("d", Date.valueOf(date)).param("old", Timestamp.from(abandonedBefore)).update() == 1
    }

    override fun finish(market: String, date: LocalDate, status: String, accounts: Int, failed: Int, now: Instant) {
        jdbc.sql("UPDATE account_meta.eod_run SET status = :s, accounts = :n, failed = :f, updated_at = :now WHERE market = :m AND trade_date = :d")
            .param("s", status).param("n", accounts).param("f", failed).param("now", Timestamp.from(now)).param("m", market)
            .param("d", Date.valueOf(date)).update()
    }

    override fun deleteBefore(cut: Instant, batch: Int): Int =
        jdbc.sql("DELETE FROM processed_event WHERE created_at < :cut LIMIT :n").param("cut", Timestamp.from(cut)).param("n", batch).update()
}
