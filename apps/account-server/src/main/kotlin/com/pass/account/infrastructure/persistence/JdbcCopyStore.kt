package com.pass.account.infrastructure.persistence

import com.pass.account.application.port.CopyStore
import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.copy.CopiedBalance
import com.pass.account.domain.copy.CopyStatus
import com.pass.account.domain.copy.ExecutionCopy
import com.pass.account.domain.copy.LedgerCopy
import com.pass.account.domain.copy.OrderCopy
import com.pass.account.domain.copy.OrderLine
import com.pass.contracts.internal.broker.BrokerAccountView
import com.pass.core.UuidV7
import com.pass.support.persistence.PersistenceClock
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

/**
 * The copy through vtgate (03 4.1). Plain SQL: every statement names `user_id` so vtgate sends it to one shard, and the
 * version-checked upsert of 03 7.2 is one statement. Holdings and summaries are in [BalanceRows].
 */
@Repository
class JdbcCopyStore(private val jdbc: JdbcClient, private val balances: BalanceRows) : CopyStore {
    /** The user's current accounts; a round replaced by a reset (B4) stays in the table but is not listed. */
    override fun ledgers(userId: String): List<LedgerCopy> =
        jdbc.sql("SELECT * FROM ledger WHERE user_id = :u AND close_reason IS NULL ORDER BY market").param("u", userId).query(::ledger).list()

    override fun ledger(userId: String, accountId: String): LedgerCopy? =
        jdbc.sql("SELECT * FROM ledger WHERE user_id = :u AND account_id = :a").param("u", userId).param("a", accountId)
            .query(::ledger).optional().orElse(null)

    override fun upsertLedger(userId: String, account: BrokerAccountView) {
        jdbc.sql(
            """
            INSERT INTO ledger (user_id, account_id, market, broker, environment, currency, status, version, generation, opened_at,
              created_at, updated_at)
            VALUES (:u, :a, :market, :broker, :env, :currency, 'ACTIVE', 0, :generation, :openedAt, :now, :now)
            ON DUPLICATE KEY UPDATE environment = VALUES(environment), generation = VALUES(generation),
              opened_at = COALESCE(VALUES(opened_at), opened_at), updated_at = VALUES(updated_at)
            """.trimIndent(),
        ).param("u", userId).param("a", account.accountId).param("market", account.market.name).param("broker", account.broker.name)
            .param("env", account.environment).param("currency", account.currency.name).param("generation", account.generation ?: 1)
            .param("openedAt", account.openedAt?.let(Timestamp::from)).param("now", now()).update()
    }

    override fun closeReset(userId: String, accountId: String): Boolean =
        jdbc.sql("UPDATE ledger SET close_reason = 'RESET', updated_at = :now WHERE user_id = :u AND account_id = :a AND close_reason IS NULL")
            .param("now", now()).param("u", userId).param("a", accountId).update() == 1

    @Transactional
    override fun replaceBalance(userId: String, accountId: String, balance: CopiedBalance): Boolean {
        val changed = jdbc.sql(
            """
            UPDATE ledger SET status = 'ACTIVE', snapshot_at = :asOf, version = version + 1, updated_at = :now
            WHERE user_id = :u AND account_id = :a AND (snapshot_at IS NULL OR snapshot_at <= :asOf)
            """.trimIndent(),
        ).param("asOf", Timestamp.from(balance.snapshot.updatedAt)).param("now", now()).param("u", userId).param("a", accountId).update()
        // 0 rows: unknown account, or a newer snapshot already landed (two refreshes raced) — keep the newer one.
        if (changed == 0) return false
        balances.write(userId, accountId, balance)
        return true
    }

    override fun balance(userId: String, ledger: LedgerCopy): AccountSnapshot? = balances.read(userId, ledger)

    override fun markStale(userId: String, accountId: String) {
        jdbc.sql("UPDATE ledger SET status = 'STALE', updated_at = :now WHERE user_id = :u AND account_id = :a")
            .param("now", now()).param("u", userId).param("a", accountId).update()
    }

    override fun touched(userId: String, accountId: String, at: Instant) {
        jdbc.sql("UPDATE ledger SET last_event_at = GREATEST(COALESCE(last_event_at, :at), :at), updated_at = :now WHERE user_id = :u AND account_id = :a")
            .param("at", Timestamp.from(at)).param("now", now()).param("u", userId).param("a", accountId).update()
    }

    override fun reconciled(userId: String, accountId: String, at: Instant, reason: String, result: String, differences: List<String>) {
        // drift_streak (V3): FIXED in a row; MATCHED resets it, FAILED leaves it (nothing was compared).
        jdbc.sql(
            """
            UPDATE ledger SET last_reconciled_at = :at, updated_at = :now,
              drift_streak = CASE :result WHEN 'FIXED' THEN drift_streak + 1 WHEN 'MATCHED' THEN 0 ELSE drift_streak END
            WHERE user_id = :u AND account_id = :a
            """.trimIndent(),
        ).param("at", Timestamp.from(at)).param("now", now()).param("result", result).param("u", userId).param("a", accountId).update()
        jdbc.sql(
            """
            INSERT INTO reconcile_run (user_id, account_id, run_id, reason, result, diff_count, diff_summary, created_at, updated_at)
            VALUES (:u, :a, :run, :reason, :result, :count, :summary, :now, :now)
            """.trimIndent(),
        ).param("u", userId).param("a", accountId).param("run", UuidV7.next().toString()).param("reason", reason).param("result", result)
            .param("count", differences.size).param("summary", differences.joinToString(",").take(1000).ifEmpty { null })
            .param("now", now()).update()
    }

    override fun applyOrder(order: OrderCopy): Boolean = OrderRows.upsert(jdbc, order, now())

    override fun addExecution(execution: ExecutionCopy): Boolean = OrderRows.insertFill(jdbc, execution, now())

    override fun orders(userId: String, accountId: String, limit: Int): List<OrderLine> = OrderRows.recent(jdbc, userId, accountId, limit)

    override fun orderLines(userId: String, orderIds: Collection<String>): Map<String, OrderLine> =
        if (orderIds.isEmpty()) emptyMap() else OrderRows.byIds(jdbc, userId, orderIds).associateBy { it.orderId }

    override fun fixOrder(userId: String, ledger: LedgerCopy, line: OrderLine, insert: Boolean) =
        if (insert) OrderRows.insertClosed(jdbc, userId, ledger, line, now()) else OrderRows.setClosed(jdbc, userId, line, now())

    override fun staleOpenOrders(before: Instant, limit: Int): List<com.pass.account.domain.copy.OpenOrderRef> = jdbc.sql(
        """
        SELECT user_id, account_id, order_id FROM order_copy
        WHERE status NOT IN ('FILLED', 'CANCELED', 'REJECTED') AND changed_at < :before
        ORDER BY COALESCE(checked_at, changed_at) LIMIT :limit
        """.trimIndent(),
    ).param("before", Timestamp.from(before)).param("limit", limit)
        .query { rs, _ -> com.pass.account.domain.copy.OpenOrderRef(rs.getString("user_id"), rs.getString("account_id"), rs.getString("order_id")) }
        .list()

    override fun orderChecked(userId: String, orderId: String, at: Instant) {
        jdbc.sql("UPDATE order_copy SET checked_at = :at WHERE user_id = :u AND order_id = :id")
            .param("at", Timestamp.from(at)).param("u", userId).param("id", orderId).update()
    }

    override fun removeOrphan(userId: String, orderId: String, before: Instant): Boolean = jdbc.sql(
        """
        DELETE FROM order_copy WHERE user_id = :u AND order_id = :id
          AND status NOT IN ('FILLED', 'CANCELED', 'REJECTED') AND changed_at < :before
        """.trimIndent(),
    ).param("u", userId).param("id", orderId).param("before", Timestamp.from(before)).update() == 1

    /** A scatter query across shards on purpose: the job looks at every user. Small by design (only changed or STALE ones). */
    override fun needingReconcile(limit: Int): List<LedgerCopy> = jdbc.sql(
        """
        SELECT * FROM ledger WHERE close_reason IS NULL AND (status = 'STALE'
           OR (last_event_at IS NOT NULL AND (last_reconciled_at IS NULL OR last_event_at > last_reconciled_at)))
        LIMIT :limit
        """.trimIndent(),
    ).param("limit", limit).query(::ledger).list()

    /** A scatter count across shards, once per reconcile job run (not per scrape). */
    override fun driftingAccounts(minStreak: Int): Int =
        jdbc.sql("SELECT COUNT(*) FROM ledger WHERE drift_streak >= :min").param("min", minStreak).query(Int::class.java).single()

    private fun now() = Timestamp.from(PersistenceClock.now())

    private fun ledger(rs: ResultSet, @Suppress("UNUSED_PARAMETER") row: Int) = LedgerCopy(
        rs.getString("user_id"), rs.getString("account_id"), rs.getString("market"), rs.getString("environment"),
        rs.getString("currency"), CopyStatus.valueOf(rs.getString("status")), rs.getTimestamp("snapshot_at")?.toInstant(),
        rs.getTimestamp("last_event_at")?.toInstant(), rs.getTimestamp("last_reconciled_at")?.toInstant(), rs.getLong("version"),
        rs.getInt("generation"), rs.getTimestamp("opened_at")?.toInstant(), rs.getString("close_reason"),
    )
}
