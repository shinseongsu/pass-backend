package com.pass.broker.virtual.infrastructure.persistence

import com.pass.broker.virtual.application.port.LedgerReads
import com.pass.broker.virtual.application.port.LedgerSearch
import com.pass.broker.virtual.domain.LedgerEntry
import com.pass.broker.virtual.domain.QLedgerEntry
import com.querydsl.core.types.dsl.BooleanExpression
import com.querydsl.jpa.impl.JPAQueryFactory
import org.springframework.stereotype.Repository

/**
 * Operators' ledger lines (02 6.3.1) with QueryDSL on `ix_ledger_account_time (account_id, occurred_at)`: newest first, a
 * keyset cursor on (occurred_at, entry_id) so lines written in the same microsecond are neither skipped nor repeated.
 */
@Repository
class QueryLedgerReads(private val queries: JPAQueryFactory) : LedgerReads {
    private val entry = QLedgerEntry.ledgerEntry

    override fun lines(search: LedgerSearch): List<LedgerEntry> {
        val conditions = listOfNotNull(
            entry.accountId.eq(search.accountId),
            search.types.takeIf { it.isNotEmpty() }?.let(entry.entryType::`in`),
            search.from?.let(entry.occurredAt::goe),
            search.to?.let(entry.occurredAt::lt),
            search.before?.let { (at, id) -> entry.occurredAt.lt(at).or(entry.occurredAt.eq(at).and(entry.entryId.lt(id))) },
        )
        return queries.selectFrom(entry).where(*conditions.toTypedArray<BooleanExpression>())
            .orderBy(entry.occurredAt.desc(), entry.entryId.desc()).limit(search.limit.toLong()).fetch()
    }
}
