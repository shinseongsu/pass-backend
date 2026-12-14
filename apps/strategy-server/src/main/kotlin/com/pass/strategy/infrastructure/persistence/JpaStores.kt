package com.pass.strategy.infrastructure.persistence

import com.pass.core.Market
import com.pass.strategy.application.port.SignalStore
import com.pass.strategy.application.port.StrategyStore
import com.pass.strategy.domain.SignalLog
import com.pass.strategy.domain.Strategy
import com.pass.strategy.domain.StrategyKind
import java.time.Instant
import java.time.LocalDate
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

interface StrategyRepository : JpaRepository<Strategy, String> {
    fun findByUserIdOrderByCreatedAtDesc(userId: String): List<Strategy>
    fun countByUserId(userId: String): Int
    fun findByEnabledTrue(): List<Strategy>
    @Query("select s from Strategy s where s.enabled = true and s.kind = :kind and s.market = :market and (s.nextRunOn is null or s.nextRunOn <= :today)")
    fun due(kind: StrategyKind, market: Market, today: LocalDate): List<Strategy>
    @Query("select s from Strategy s order by s.createdAt desc")
    fun recent(page: Pageable): List<Strategy>
    @Query("select s from Strategy s where s.kind = :kind and s.market = :market and s.symbol = :symbol and s.state <> :done")
    fun open(kind: StrategyKind, market: Market, symbol: String, done: com.pass.strategy.domain.StrategyState): List<Strategy>
}

interface SignalRepository : JpaRepository<SignalLog, String> {
    fun findByClientOrderId(clientOrderId: String): SignalLog?
    @Query("select s from SignalLog s where s.userId = :userId and (:strategyId is null or s.strategyId = :strategyId) order by s.createdAt desc")
    fun ofUser(userId: String, strategyId: String?, page: Pageable): List<SignalLog>
    @Query("select s from SignalLog s order by s.createdAt desc")
    fun recent(page: Pageable): List<SignalLog>
    @Query("select s from SignalLog s where s.clientOrderId is not null and s.orderResult is null")
    fun unanswered(): List<SignalLog>
    @Query("select s.strategyId, count(s) from SignalLog s where s.strategyId in :ids and s.clientOrderId is not null and s.createdAt >= :since group by s.strategyId")
    fun ordersSince(ids: Collection<String>, since: Instant): List<Array<Any>>
    @Modifying
    @Query(nativeQuery = true, value = "UPDATE signal_log SET order_id = :orderId, order_result = :result, reject_code = :code, " +
        "updated_at = :now WHERE id = :id AND order_version = 0")
    fun answer(id: String, orderId: String?, result: String, code: String?, now: Instant): Int
    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM signal_log WHERE created_at < :before ORDER BY created_at LIMIT :limit")
    fun deleteOlderThan(before: Instant, limit: Int): Int
}

/** JPA behind the application ports (07 A4). */
@Component
class JpaStrategyStore(private val repository: StrategyRepository) : StrategyStore {
    override fun find(id: String): Strategy? = repository.findById(id).orElse(null)
    override fun ofUser(userId: String) = repository.findByUserIdOrderByCreatedAtDesc(userId)
    override fun countOfUser(userId: String) = repository.countByUserId(userId)
    override fun enabled() = repository.findByEnabledTrue()
    override fun dueRegularBuys(market: Market, today: LocalDate) = repository.due(StrategyKind.REGULAR_BUY, market, today)
    override fun recent(limit: Int) = repository.recent(Pageable.ofSize(limit))
    override fun openPriceConditions(market: Market, symbol: String) =
        repository.open(StrategyKind.PRICE_CONDITION, market, symbol, com.pass.strategy.domain.StrategyState.DONE)
    override fun save(strategy: Strategy): Strategy = repository.saveAndFlush(strategy)
    override fun delete(strategy: Strategy) = repository.delete(strategy)
}

@Component
class JpaSignalStore(private val repository: SignalRepository) : SignalStore {
    override fun insert(signal: SignalLog): SignalLog = repository.saveAndFlush(signal)
    override fun save(signal: SignalLog): SignalLog = repository.saveAndFlush(signal)
    override fun byClientOrderId(clientOrderId: String) = repository.findByClientOrderId(clientOrderId)

    @Transactional
    override fun answer(signalId: String, orderId: String?, result: String, rejectCode: String?) {
        repository.answer(signalId, orderId, result, rejectCode, com.pass.support.persistence.PersistenceClock.now())
    }

    override fun find(signalId: String): SignalLog? = repository.findById(signalId).orElse(null)
    override fun ofUser(userId: String, strategyId: String?, limit: Int) = repository.ofUser(userId, strategyId, Pageable.ofSize(limit))
    override fun recent(limit: Int) = repository.recent(Pageable.ofSize(limit))
    override fun unanswered() = repository.unanswered()
    override fun ordersSince(strategyIds: Collection<String>, since: Instant): Map<String, Int> =
        if (strategyIds.isEmpty()) emptyMap() else repository.ordersSince(strategyIds, since).associate { it[0] as String to (it[1] as Long).toInt() }

    @Transactional
    override fun deleteOlderThan(before: Instant, limit: Int) = repository.deleteOlderThan(before, limit)
}

interface BacktestRepository : JpaRepository<com.pass.strategy.domain.backtest.Backtest, String> {
    @Query("select b from Backtest b where b.userId = :userId and (:strategyId is null or b.strategyId = :strategyId) order by b.createdAt desc")
    fun ofUser(userId: String, strategyId: String?, page: Pageable): List<com.pass.strategy.domain.backtest.Backtest>
    @Query("select count(b) from Backtest b where b.userId = :userId and b.status in :statuses")
    fun countIn(userId: String, statuses: Collection<com.pass.strategy.domain.backtest.BacktestStatus>): Int
    fun countByUserIdAndCreatedAtGreaterThanEqual(userId: String, since: Instant): Int
    @Modifying
    @Query(nativeQuery = true, value = "DELETE FROM backtest WHERE user_id = :userId AND status IN ('DONE','FAILED') AND id NOT IN " +
        "(SELECT id FROM (SELECT id FROM backtest WHERE user_id = :userId ORDER BY created_at DESC LIMIT :keep) newest)")
    fun trim(userId: String, keep: Int): Int
    @Modifying
    @Query(nativeQuery = true, value = "UPDATE backtest SET status = 'FAILED', error_code = :code, finished_at = :at, updated_at = :at " +
        "WHERE status IN ('QUEUED','RUNNING')")
    fun failOpen(code: String, at: Instant): Int
}

/** 07 A15-6. */
@Component
class JpaBacktestStore(private val repository: BacktestRepository) : com.pass.strategy.application.port.BacktestStore {
    override fun insert(backtest: com.pass.strategy.domain.backtest.Backtest) = repository.saveAndFlush(backtest)
    override fun save(backtest: com.pass.strategy.domain.backtest.Backtest) = repository.saveAndFlush(backtest)
    override fun find(id: String): com.pass.strategy.domain.backtest.Backtest? = repository.findById(id).orElse(null)
    override fun ofUser(userId: String, strategyId: String?, limit: Int) = repository.ofUser(userId, strategyId, Pageable.ofSize(limit))
    override fun openOf(userId: String) = repository.countIn(userId,
        listOf(com.pass.strategy.domain.backtest.BacktestStatus.QUEUED, com.pass.strategy.domain.backtest.BacktestStatus.RUNNING))
    override fun countSince(userId: String, since: Instant) = repository.countByUserIdAndCreatedAtGreaterThanEqual(userId, since)

    @Transactional
    override fun trim(userId: String, keep: Int) { repository.trim(userId, keep) }

    @Transactional
    override fun failOpen(code: String, at: Instant) = repository.failOpen(code, at)
}

interface PriceJumpRepository : JpaRepository<com.pass.strategy.domain.PriceJumpDay, String> {
    @Query("select d from PriceJumpDay d where d.canceled = false and d.jumpOn between :from and :to")
    fun between(from: LocalDate, to: LocalDate): List<com.pass.strategy.domain.PriceJumpDay>
    @Query("select d from PriceJumpDay d where d.canceled = false and d.settledAt is null and d.jumpOn <= :day")
    fun unsettled(day: LocalDate): List<com.pass.strategy.domain.PriceJumpDay>
}

/** 07 A7 권리락일. */
@Component
class JpaPriceJumpStore(private val repository: PriceJumpRepository) : com.pass.strategy.application.port.PriceJumpStore {
    override fun find(actionId: String): com.pass.strategy.domain.PriceJumpDay? = repository.findById(actionId).orElse(null)
    override fun save(day: com.pass.strategy.domain.PriceJumpDay) = repository.saveAndFlush(day)
    override fun between(from: LocalDate, to: LocalDate) = repository.between(from, to)
    override fun unsettled(day: LocalDate) = repository.unsettled(day)
}
