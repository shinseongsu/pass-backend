package com.pass.broker.virtual.infrastructure.persistence

import com.pass.broker.virtual.application.port.LedgerAudit
import com.pass.broker.virtual.application.port.LedgerHold
import com.pass.broker.virtual.domain.LedgerTotals
import com.pass.core.Market
import com.pass.core.UuidV7
import com.pass.support.persistence.PersistenceClock
import java.sql.Timestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.databind.json.JsonMapper

/** Plain SQL sums for 원장 대사 (09 9장); runs inside the reconciler's transaction, after the account and cash are locked. */
@Repository
class JdbcLedgerAudit(private val jdbc: JdbcClient, private val mapper: JsonMapper) : LedgerAudit {
    override fun openAccountIds(market: Market): List<String> =
        jdbc.sql("SELECT account_id FROM virtual_account WHERE status = 'OPEN' AND market = :market ORDER BY account_id")
            .param("market", market.name).query { rs, _ -> rs.getString(1) }.list()

    override fun balances(accountId: String): LedgerTotals {
        val cash = jdbc.sql("SELECT total, reserved FROM cash_balance WHERE account_id = :a").param("a", accountId)
            .query { rs, _ -> rs.getBigDecimal(1) to rs.getBigDecimal(2) }.single()
        val positions = jdbc.sql("SELECT symbol, quantity, reserved_quantity FROM position WHERE account_id = :a").param("a", accountId)
            .query { rs, _ -> Triple(rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3)) }.list()
        return LedgerTotals(cash.first, cash.second, positions.associate { it.first to it.second }, positions.associate { it.first to it.third })
    }

    override fun ledger(accountId: String): LedgerTotals {
        val cash = jdbc.sql("SELECT COALESCE(SUM(cash_delta), 0), COALESCE(SUM(reserved_delta), 0) FROM ledger_entry WHERE account_id = :a")
            .param("a", accountId).query { rs, _ -> rs.getBigDecimal(1) to rs.getBigDecimal(2) }.single()
        val positions = jdbc.sql(
            """
            SELECT symbol, COALESCE(SUM(quantity_delta), 0), COALESCE(SUM(reserved_quantity_delta), 0)
            FROM ledger_entry WHERE account_id = :a AND symbol IS NOT NULL GROUP BY symbol
            """.trimIndent(),
        ).param("a", accountId).query { rs, _ -> Triple(rs.getString(1), rs.getBigDecimal(2), rs.getBigDecimal(3)) }.list()
        return LedgerTotals(cash.first, cash.second, positions.associate { it.first to it.second }, positions.associate { it.first to it.third })
    }

    override fun record(accountId: String, market: Market, differences: List<String>) {
        val now = Timestamp.from(PersistenceClock.now())
        jdbc.sql(
            """
            INSERT INTO ledger_check (id, account_id, market, result, detail, checked_at, created_at, updated_at)
            VALUES (:id, :account, :market, :result, :detail, :now, :now, :now)
            """.trimIndent(),
        ).param("id", UuidV7.next().toString()).param("account", accountId).param("market", market.name)
            .param("result", if (differences.isEmpty()) "MATCH" else "MISMATCH")
            .param("detail", mapper.writeValueAsString(mapOf("differences" to differences))).param("now", now).update()
    }

    override fun holds(): List<LedgerHold> = jdbc.sql(
        """
        SELECT a.account_id, a.user_id, a.market, a.order_hold,
          (SELECT c.detail FROM ledger_check c WHERE c.account_id = a.account_id AND c.result = 'MISMATCH' ORDER BY c.checked_at DESC LIMIT 1),
          (SELECT MAX(c.checked_at) FROM ledger_check c WHERE c.account_id = a.account_id AND c.result = 'MISMATCH')
        FROM virtual_account a WHERE a.status = 'OPEN' AND a.order_hold IS NOT NULL ORDER BY a.account_id LIMIT 500
        """.trimIndent(),
    ).query { rs, _ ->
        val detail = rs.getString(5)?.let { (mapper.readValue(it, Map::class.java)["differences"] as? List<*>)?.map(Any?::toString) }.orEmpty()
        LedgerHold(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), detail, rs.getTimestamp(6)?.toInstant())
    }.list()

}
