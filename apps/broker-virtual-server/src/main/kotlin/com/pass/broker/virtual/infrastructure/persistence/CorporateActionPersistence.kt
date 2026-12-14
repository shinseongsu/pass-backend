package com.pass.broker.virtual.infrastructure.persistence

import com.pass.broker.virtual.application.port.CorporateActionStore
import com.pass.broker.virtual.application.port.Holder
import com.pass.broker.virtual.domain.CorporateActionEntry
import com.pass.broker.virtual.domain.EntryKey
import com.pass.broker.virtual.domain.EntryStatus
import com.pass.core.Market
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import java.sql.Timestamp
import java.time.Instant
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

interface CorporateActionEntryRepository : JpaRepository<CorporateActionEntry, EntryKey> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select e from CorporateActionEntry e where e.key = :key")
    fun lock(key: EntryKey): CorporateActionEntry?

    @Query("select e.key.accountId from CorporateActionEntry e where e.key.actionId = :actionId and e.status = :status order by e.key.accountId")
    fun accounts(actionId: String, status: EntryStatus): List<String>

    fun findByKeyAccountIdOrderByCreatedAtDesc(accountId: String, page: Pageable): List<CorporateActionEntry>
}

/**
 * 권리 entries with JPA; the holder lookups are plain SQL over the ledger and positions. "Held before the cutoff" sums the
 * ledger's quantity changes of the symbol written before the ex-date started (`ix_ledger_symbol_time`), so a late call still
 * finds the holdings of the last day with the right (09 4.2-2).
 */
@Repository
class CorporateActionPersistence(
    private val entries: CorporateActionEntryRepository,
    private val entities: EntityManager,
    private val jdbc: JdbcClient,
) : CorporateActionStore {
    override fun lock(actionId: String, accountId: String) = entries.lock(EntryKey(actionId, accountId))

    override fun insert(entry: CorporateActionEntry) { entities.persist(entry); entities.flush() }

    override fun save(entry: CorporateActionEntry) { entries.save(entry) }

    override fun holdersBefore(market: Market, symbol: String, cutoff: Instant): List<Holder> = jdbc.sql(
        """
        SELECT l.account_id, SUM(l.quantity_delta) AS qty, MAX(p.exchange) AS exchange
        FROM ledger_entry l
        JOIN virtual_account a ON a.account_id = l.account_id
        LEFT JOIN position p ON p.account_id = l.account_id AND p.symbol = l.symbol
        WHERE l.symbol = :symbol AND l.occurred_at < :cutoff AND l.quantity_delta IS NOT NULL
          AND a.status = 'OPEN' AND a.market = :market
        GROUP BY l.account_id HAVING SUM(l.quantity_delta) > 0 ORDER BY l.account_id
        """.trimIndent(),
    ).param("symbol", symbol).param("cutoff", Timestamp.from(cutoff)).param("market", market.name)
        .query { rs, _ -> Holder(rs.getString(1), rs.getBigDecimal(2), rs.getString(3)) }.list()

    override fun holdersNow(market: Market, symbol: String): List<String> = jdbc.sql(
        """
        SELECT p.account_id FROM position p JOIN virtual_account a ON a.account_id = p.account_id
        WHERE p.symbol = :symbol AND p.quantity > 0 AND a.status = 'OPEN' AND a.market = :market ORDER BY p.account_id
        """.trimIndent(),
    ).param("symbol", symbol).param("market", market.name).query { rs, _ -> rs.getString(1) }.list()

    override fun accountsOf(actionId: String, status: EntryStatus): List<String> = entries.accounts(actionId, status)

    override fun ofAccount(accountId: String, limit: Int) = entries.findByKeyAccountIdOrderByCreatedAtDesc(accountId, PageRequest.of(0, limit))

    override fun heldSymbols(market: Market): List<String> = jdbc.sql(
        """
        SELECT DISTINCT p.symbol FROM position p JOIN virtual_account a ON a.account_id = p.account_id
        WHERE p.quantity > 0 AND a.status = 'OPEN' AND a.market = :market ORDER BY p.symbol LIMIT 2000
        """.trimIndent(),
    ).param("market", market.name).query { rs, _ -> rs.getString(1) }.list()
}
