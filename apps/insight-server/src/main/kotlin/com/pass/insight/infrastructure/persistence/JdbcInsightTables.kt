package com.pass.insight.infrastructure.persistence

import com.pass.insight.application.port.InsightTables
import com.pass.insight.application.port.IssuerRow
import com.pass.insight.application.port.RankingSetting
import com.pass.insight.application.port.SourceRow
import com.pass.insight.domain.StockRef
import com.pass.support.persistence.PersistenceClock
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.LocalDate
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component

/** MySQL `insight` (07 C4) with JdbcClient: three small tables, no entity graph to keep. Times are UTC. */
@Component
class JdbcInsightTables(private val jdbc: JdbcClient) : InsightTables {
    override fun source(code: String): SourceRow? =
        jdbc.sql("SELECT * FROM source_config WHERE code = ?").param(code).query { rs, _ -> source(rs) }.optional().orElse(null)

    override fun sources(): List<SourceRow> = jdbc.sql("SELECT * FROM source_config ORDER BY code").query { rs, _ -> source(rs) }.list()

    override fun saveSource(row: SourceRow) {
        jdbc.sql("""INSERT INTO source_config (code, enabled, poll_interval_sec, cursor_value, paused_until, last_run_at, last_result, last_error, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE enabled = VALUES(enabled), poll_interval_sec = VALUES(poll_interval_sec),
            cursor_value = VALUES(cursor_value), paused_until = VALUES(paused_until), last_run_at = VALUES(last_run_at),
            last_result = VALUES(last_result), last_error = VALUES(last_error), updated_at = VALUES(updated_at)""")
            .params(listOf(row.code, row.enabled, row.pollIntervalSec, row.cursorValue, row.pausedUntil, row.lastRunAt?.let(Timestamp::from),
                row.lastResult, row.lastError, Timestamp.from(PersistenceClock.now()))).update()
    }

    override fun issuer(stock: StockRef): IssuerRow? = jdbc.sql("SELECT * FROM issuer_map WHERE market = ? AND symbol = ?")
        .params(stock.market, stock.symbol).query { rs, _ ->
            IssuerRow(rs.getString("market"), rs.getString("symbol"), rs.getString("dart_corp_code"), rs.getString("sec_cik"),
                rs.getString("company_name"), rs.getString("sector_code"), rs.getString("sector_name"), rs.getObject("checked_on", LocalDate::class.java))
        }.optional().orElse(null)

    override fun saveIssuer(row: IssuerRow) {
        jdbc.sql("""INSERT INTO issuer_map (market, symbol, dart_corp_code, sec_cik, company_name, sector_code, sector_name, checked_on, updated_at)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE dart_corp_code = VALUES(dart_corp_code), sec_cik = VALUES(sec_cik),
            company_name = VALUES(company_name), sector_code = VALUES(sector_code), sector_name = VALUES(sector_name),
            checked_on = VALUES(checked_on), updated_at = VALUES(updated_at)""")
            .params(listOf(row.market, row.symbol, row.dartCorpCode, row.secCik, row.companyName?.take(200), row.sectorCode,
                row.sectorName?.take(200), row.checkedOn, Timestamp.from(PersistenceClock.now()))).update()
    }

    override fun ranking(code: String): RankingSetting? = jdbc.sql("SELECT * FROM ranking_config WHERE code = ?").param(code)
        .query { rs, _ -> RankingSetting(rs.getString("code"), rs.getLong("window_sec"), rs.getInt("top_n"), rs.getBoolean("enabled")) }
        .optional().orElse(null)

    private fun source(rs: ResultSet) = SourceRow(rs.getString("code"), rs.getBoolean("enabled"), rs.getInt("poll_interval_sec"),
        rs.getString("cursor_value"), rs.getObject("paused_until", LocalDate::class.java),
        rs.getTimestamp("last_run_at")?.toInstant(), rs.getString("last_result"), rs.getString("last_error"))
}
