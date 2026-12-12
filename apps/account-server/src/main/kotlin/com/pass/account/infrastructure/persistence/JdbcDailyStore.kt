package com.pass.account.infrastructure.persistence

import com.pass.account.application.port.DailyStore
import com.pass.account.domain.daily.DailyHolding
import com.pass.account.domain.daily.DailySnapshot
import com.pass.support.logging.TraceIds
import com.pass.support.persistence.PersistenceClock
import java.math.BigDecimal
import java.sql.Date
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.Instant
import java.time.LocalDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/** `daily_account_snapshot` and `balance_snapshot` history through vtgate (03 4.1). Every statement names `user_id`: one shard. */
@Repository
class JdbcDailyStore(private val jdbc: JdbcClient, private val json: JsonMapper) : DailyStore {
    override fun previousClose(userId: String, accountId: String, before: LocalDate): DailySnapshot? = jdbc.sql(
        """
        SELECT * FROM daily_account_snapshot WHERE user_id = :u AND account_id = :a AND trade_date < :d
        ORDER BY trade_date DESC, revision DESC LIMIT 1
        """.trimIndent(),
    ).param("u", userId).param("a", accountId).param("d", Date.valueOf(before)).query(::row).optional().orElse(null)

    override fun lastTotalBefore(userId: String, accountId: String, before: Instant): BigDecimal? = jdbc.sql(
        """
        SELECT total_assets FROM balance_snapshot WHERE user_id = :u AND account_id = :a AND as_of < :t AND total_assets IS NOT NULL
        ORDER BY as_of DESC LIMIT 1
        """.trimIndent(),
    ).param("u", userId).param("a", accountId).param("t", Timestamp.from(before)).query(BigDecimal::class.java).optional().orElse(null)

    override fun firstTotal(userId: String, accountId: String): BigDecimal? = jdbc.sql(
        """
        SELECT total_assets FROM balance_snapshot WHERE user_id = :u AND account_id = :a AND total_assets IS NOT NULL
        ORDER BY as_of LIMIT 1
        """.trimIndent(),
    ).param("u", userId).param("a", accountId).query(BigDecimal::class.java).optional().orElse(null)

    override fun addClose(snapshot: DailySnapshot): Boolean {
        val now = Timestamp.from(PersistenceClock.now())
        return jdbc.sql(
            """
            INSERT IGNORE INTO daily_account_snapshot (user_id, account_id, trade_date, revision, market, environment, currency, as_of,
              cash, purchase_amount, valuation, total_assets, realized_pnl, realized_pnl_estimated, unrealized_pnl, fx_rate, holdings,
              trace_id, created_at, updated_at)
            VALUES (:u, :a, :d, :rev, :market, :env, :currency, :asOf, :cash, :purchase, :valuation, :total, :realized, :estimated,
              :unrealized, :fx, :holdings, :trace, :now, :now)
            """.trimIndent(),
        ).param("u", snapshot.userId).param("a", snapshot.accountId).param("d", Date.valueOf(snapshot.tradeDate))
            .param("rev", snapshot.revision).param("market", snapshot.market).param("env", snapshot.environment)
            .param("currency", snapshot.currency).param("asOf", Timestamp.from(snapshot.asOf)).param("cash", snapshot.cash)
            .param("purchase", snapshot.purchaseAmount).param("valuation", snapshot.valuation).param("total", snapshot.totalAssets)
            .param("realized", snapshot.realizedPnl).param("estimated", snapshot.realizedPnlEstimated)
            .param("unrealized", snapshot.unrealizedPnl).param("fx", snapshot.fxRate)
            .param("holdings", json.writeValueAsString(snapshot.holdings)).param("trace", TraceIds.current()?.take(64))
            .param("now", now).update() == 1
    }

    override fun closes(userId: String, accountId: String, from: LocalDate, to: LocalDate): List<DailySnapshot> = jdbc.sql(
        """
        SELECT * FROM daily_account_snapshot WHERE user_id = :u AND account_id = :a AND trade_date BETWEEN :f AND :t
        ORDER BY trade_date, revision DESC
        """.trimIndent(),
    ).param("u", userId).param("a", accountId).param("f", Date.valueOf(from)).param("t", Date.valueOf(to)).query(::row).list()
        .distinctBy { it.tradeDate }

    private fun row(rs: ResultSet, @Suppress("UNUSED_PARAMETER") n: Int) = DailySnapshot(
        rs.getString("user_id"), rs.getString("account_id"), rs.getDate("trade_date").toLocalDate(), rs.getInt("revision"),
        rs.getString("market"), rs.getString("environment"), rs.getString("currency"), rs.getTimestamp("as_of").toInstant(),
        rs.dec("cash"), rs.dec("purchase_amount"), rs.dec("valuation"), rs.dec("total_assets"), rs.dec("realized_pnl"),
        rs.getBoolean("realized_pnl_estimated"), rs.dec("unrealized_pnl"), rs.dec("fx_rate"),
        json.readValue<List<DailyHolding>>(rs.getString("holdings")),
    )
}
