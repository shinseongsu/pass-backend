package com.pass.account.infrastructure.persistence

import com.pass.account.domain.AccountSnapshot
import com.pass.account.domain.AccountSummary
import com.pass.account.domain.Holding
import com.pass.account.domain.copy.CopiedBalance
import com.pass.account.domain.copy.LedgerCopy
import com.pass.core.InvestEnvironment
import com.pass.core.UuidV7
import com.pass.support.persistence.PersistenceClock
import java.math.BigDecimal
import java.sql.ResultSet
import java.sql.Timestamp
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

/** DECIMAL(20,4) comes back as `70000.0000`; answers keep broker-virtual's plain form (`70000`). */
internal fun ResultSet.dec(column: String): BigDecimal? = getBigDecimal(column)?.stripTrailingZeros()

/** `balance_snapshot` (append only) and `holding` (replaced with each snapshot), 03 4.1. Called inside the caller's transaction. */
@Component
class BalanceRows(private val jdbc: JdbcClient) {
    fun write(userId: String, accountId: String, balance: CopiedBalance) {
        val snapshot = balance.snapshot
        val id = UuidV7.next().toString()
        val now = Timestamp.from(PersistenceClock.now())
        val s = snapshot.summary
        jdbc.sql(
            """
            INSERT INTO balance_snapshot (user_id, account_id, snapshot_id, as_of, currency, valuation, purchase_amount, profit, cash,
              total_assets, holding_count, source, trace_id, created_at, updated_at)
            VALUES (:u, :a, :id, :asOf, :currency, :valuation, :purchase, :profit, :cash, :total, :count, :source, :trace, :now, :now)
            """.trimIndent(),
        ).param("u", userId).param("a", accountId).param("id", id).param("asOf", Timestamp.from(snapshot.updatedAt))
            .param("currency", snapshot.environment.currency).param("valuation", s.valuation).param("purchase", s.purchaseAmount)
            .param("profit", s.profit).param("cash", s.cash).param("total", s.totalAssets).param("count", snapshot.holdings.size)
            .param("source", balance.source.name).param("trace", balance.traceId?.take(64)).param("now", now).update()
        jdbc.sql("DELETE FROM holding WHERE user_id = :u AND account_id = :a").param("u", userId).param("a", accountId).update()
        snapshot.holdings.forEachIndexed { row, h ->
            jdbc.sql(
                """
                INSERT INTO holding (user_id, account_id, row_no, symbol, name, exchange, currency, quantity, available, average_price,
                  current_price, purchase_amount, valuation, profit, profit_rate, price_status, snapshot_id, created_at, updated_at)
                VALUES (:u, :a, :row, :symbol, :name, :exchange, :currency, :qty, :available, :avg, :price, :purchase, :valuation,
                  :profit, :rate, :status, :id, :now, :now)
                """.trimIndent(),
            ).param("u", userId).param("a", accountId).param("row", row).param("symbol", h.symbol).param("name", h.name.take(128))
                .param("exchange", h.exchange).param("currency", h.currency).param("qty", h.quantity).param("available", h.availableQuantity)
                .param("avg", h.averagePrice).param("price", h.currentPrice).param("purchase", h.purchaseAmount).param("valuation", h.valuation)
                .param("profit", h.profit).param("rate", h.profitRate).param("status", h.priceStatus).param("id", id).param("now", now).update()
        }
    }

    fun read(userId: String, ledger: LedgerCopy): AccountSnapshot? {
        val environment = InvestEnvironment.fromId(ledger.environment) ?: return null
        val summary = jdbc.sql(
            """
            SELECT as_of, valuation, purchase_amount, profit, cash, total_assets FROM balance_snapshot
            WHERE user_id = :u AND account_id = :a ORDER BY as_of DESC, snapshot_id DESC LIMIT 1
            """.trimIndent(),
        ).param("u", userId).param("a", ledger.accountId).query { rs, _ ->
            rs.getTimestamp("as_of").toInstant() to AccountSummary(rs.dec("valuation"), rs.dec("purchase_amount"),
                rs.dec("profit"), rs.dec("cash"), rs.dec("total_assets"))
        }.optional().orElse(null) ?: return null
        val holdings = jdbc.sql("SELECT * FROM holding WHERE user_id = :u AND account_id = :a ORDER BY row_no")
            .param("u", userId).param("a", ledger.accountId).query { rs, _ ->
                Holding(rs.getString("symbol"), rs.getString("name"), rs.getString("exchange"), rs.getString("currency"),
                    rs.dec("quantity")!!, rs.dec("available")!!,
                    rs.dec("average_price"), rs.dec("current_price"), rs.dec("purchase_amount"),
                    rs.dec("valuation"), rs.dec("profit"), rs.dec("profit_rate"), null,
                    rs.getString("price_status"))
            }.list()
        return AccountSnapshot(environment, summary.first, summary.second, holdings)
    }
}
