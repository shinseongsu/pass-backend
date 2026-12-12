package com.pass.risk.infrastructure.account

import com.pass.contracts.internal.account.AccountRiskSnapshot
import com.pass.risk.application.RiskLog
import com.pass.risk.application.port.AccountSnapshots
import com.pass.risk.domain.AccountFacts
import com.pass.support.internalapi.InternalClient
import com.pass.support.internalapi.get
import com.pass.support.persistence.PersistenceClock
import java.math.BigDecimal
import java.math.RoundingMode
import java.sql.Timestamp
import java.time.Clock
import java.time.Duration
import org.springframework.jdbc.core.simple.JdbcClient
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.readValue

/**
 * account-server `GET /internal/v1/accounts/{accountId}/risk-snapshot` (03 6.3) → risk `account_snapshot` (05 4-2). Called
 * during a check, before the check's transaction, only when the stored row is older than [refreshAfter] (05 6-7 "1분마다":
 * per account that is ordering, not a sweep over every account). The signed user travels in MDC (the check's caller), so
 * account answers only that user's account. Any failure keeps the stored row; the rules refuse buys when it is too old.
 */
class AccountSnapshotReader(
    private val account: InternalClient,
    private val jdbc: JdbcClient,
    private val json: JsonMapper,
    private val log: RiskLog,
    private val clock: Clock,
    private val refreshAfter: Duration = Duration.ofMinutes(1),
) : AccountSnapshots {
    override fun current(userId: String, accountId: String, fxToKrw: BigDecimal?): AccountFacts? {
        val stored = stored(accountId)?.takeIf { it.first == userId }?.second
        if (stored != null && Duration.between(stored.asOf, clock.instant()) < refreshAfter) return stored
        val fresh = try {
            account.get<AccountRiskSnapshot>("/internal/v1/accounts/$accountId/risk-snapshot")
        } catch (failure: RuntimeException) {
            log.info("risk.account-snapshot.unavailable", "accountId" to accountId, "errorClass" to failure.javaClass.simpleName)
            return stored
        }
        val rate = if (fresh.currency == "KRW") BigDecimal.ONE else fxToKrw ?: return stored
        val facts = AccountFacts(krw(fresh.totalAssets ?: return stored, rate), fresh.dailyPnl?.let { krw(it, rate) },
            fresh.positions.groupBy { it.symbol }.mapValues { (_, p) -> krw(p.sumOf { it.value }, rate) }, fresh.asOf, fresh.stale)
        save(userId, accountId, facts)
        return facts
    }

    private fun krw(amount: BigDecimal, rate: BigDecimal) = (amount * rate).setScale(4, RoundingMode.HALF_UP)

    private fun stored(accountId: String): Pair<String, AccountFacts>? = jdbc.sql("SELECT * FROM account_snapshot WHERE account_id = :a")
        .param("a", accountId).query { rs, _ ->
            rs.getString("user_id") to AccountFacts(rs.getBigDecimal("total_asset_krw"), rs.getBigDecimal("daily_pnl_krw"),
                json.readValue<Map<String, String>>(rs.getString("positions")).mapValues { BigDecimal(it.value) },
                rs.getTimestamp("as_of").toInstant(), rs.getBoolean("stale"))
        }.optional().orElse(null)

    private fun save(userId: String, accountId: String, facts: AccountFacts) {
        val now = Timestamp.from(PersistenceClock.now())
        jdbc.sql(
            """
            INSERT INTO account_snapshot (account_id, user_id, total_asset_krw, daily_pnl_krw, positions, stale, as_of, created_at, updated_at)
            VALUES (:a, :u, :total, :pnl, :positions, :stale, :asOf, :now, :now)
            ON DUPLICATE KEY UPDATE user_id = VALUES(user_id), total_asset_krw = VALUES(total_asset_krw), daily_pnl_krw = VALUES(daily_pnl_krw),
              positions = VALUES(positions), stale = VALUES(stale), as_of = VALUES(as_of), updated_at = VALUES(updated_at)
            """.trimIndent(),
        ).param("a", accountId).param("u", userId).param("total", facts.totalKrw).param("pnl", facts.dailyPnlKrw)
            .param("positions", json.writeValueAsString(facts.positionsKrw.mapValues { it.value.toPlainString() }))
            .param("stale", facts.stale).param("asOf", Timestamp.from(facts.asOf)).param("now", now).update()
    }
}
