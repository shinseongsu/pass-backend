package com.pass.corporateaction.infrastructure.persistence

import com.pass.core.UuidV7
import com.pass.corporateaction.application.port.ActionStore
import com.pass.corporateaction.application.port.CollectRun
import com.pass.corporateaction.domain.ActionStatus
import com.pass.corporateaction.domain.CorporateAction
import jakarta.persistence.EntityManager
import jakarta.persistence.LockModeType
import java.sql.Timestamp
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

interface CorporateActionRepository : JpaRepository<CorporateAction, String> {
    fun findBySourceAndSourceKey(source: String, sourceKey: String): CorporateAction?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from CorporateAction a where a.id = :id")
    fun lock(id: String): CorporateAction?

    @Query("select a from CorporateAction a where a.status in :statuses and a.confirmed = true and a.held = false order by a.id")
    fun open(statuses: Collection<ActionStatus>): List<CorporateAction>

    fun findAllByOrderByUpdatedAtDesc(page: Pageable): List<CorporateAction>
}

@Repository
class ActionPersistence(
    private val repository: CorporateActionRepository,
    private val entities: EntityManager,
    private val jdbc: JdbcClient,
) : ActionStore {
    override fun bySource(source: String, sourceKey: String) = repository.findBySourceAndSourceKey(source, sourceKey)
    override fun find(id: String): CorporateAction? = repository.findById(id).orElse(null)
    override fun lock(id: String) = repository.lock(id)
    override fun insert(action: CorporateAction) { entities.persist(action); entities.flush() }
    override fun save(action: CorporateAction) { repository.save(action) }
    override fun open() = repository.open(listOf(ActionStatus.SCHEDULED, ActionStatus.ENTITLED))
    override fun recent(limit: Int) = repository.findAllByOrderByUpdatedAtDesc(PageRequest.of(0, limit))

    override fun recordRun(run: CollectRun) {
        jdbc.sql(
            """
            INSERT INTO collect_run (id, source, started_at, finished_at, result, fetched, upserted, error_code, created_at, updated_at)
            VALUES (:id, :source, :started, :finished, :result, :fetched, :upserted, :code, :finished, :finished)
            """.trimIndent(),
        ).param("id", UuidV7.next().toString()).param("source", run.source).param("started", Timestamp.from(run.startedAt))
            .param("finished", Timestamp.from(run.finishedAt)).param("result", run.result).param("fetched", run.fetched)
            .param("upserted", run.upserted).param("code", run.errorCode).update()
    }

    override fun lastRuns(): List<CollectRun> = jdbc.sql(
        """
        SELECT r.source, r.started_at, r.finished_at, r.result, r.fetched, r.upserted, r.error_code FROM collect_run r
        WHERE r.started_at = (SELECT MAX(x.started_at) FROM collect_run x WHERE x.source = r.source) ORDER BY r.source
        """.trimIndent(),
    ).query { rs, _ ->
        CollectRun(rs.getString(1), rs.getTimestamp(2).toInstant(), rs.getTimestamp(3).toInstant(), rs.getString(4), rs.getInt(5),
            rs.getInt(6), rs.getString(7))
    }.list()
}
