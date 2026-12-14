package com.pass.strategy.domain.backtest

import com.pass.core.Market
import com.pass.strategy.domain.StrategyKind
import com.pass.support.persistence.AuditedEntity
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table
import java.time.Instant
import java.time.LocalDate

enum class BacktestStatus { QUEUED, RUNNING, DONE, FAILED }

/**
 * One backtest of one user (07 A15-6). [params] is the strategy setting as run (JSON), so the result keeps matching after
 * the strategy is changed or deleted. [result] is the A15-7 JSON once DONE.
 */
@Entity
@Table(name = "backtest")
class Backtest(
    @Id val id: String,
    @Column(name = "user_id") val userId: String,
    @Column(name = "strategy_id") val strategyId: String?,
    @Column(name = "strategy_name") val strategyName: String?,
    @Enumerated(EnumType.STRING) val kind: StrategyKind,
    @Enumerated(EnumType.STRING) val market: Market,
    val exchange: String,
    val symbol: String,
    val params: String,
    @Column(name = "bar_interval") val interval: String,
    @Column(name = "from_date") val fromDate: LocalDate,
    @Column(name = "to_date") val toDate: LocalDate,
) : AuditedEntity() {
    @Enumerated(EnumType.STRING)
    var status: BacktestStatus = BacktestStatus.QUEUED
        protected set

    @Column(name = "error_code")
    var errorCode: String? = null
        protected set

    var result: String? = null
        protected set

    @Column(name = "finished_at")
    var finishedAt: Instant? = null
        protected set

    fun start() {
        check(status == BacktestStatus.QUEUED) { "only a queued backtest starts" }
        status = BacktestStatus.RUNNING
    }

    fun finish(result: String, at: Instant) {
        status = BacktestStatus.DONE
        this.result = result
        finishedAt = at
    }

    fun fail(code: String, at: Instant) {
        status = BacktestStatus.FAILED
        errorCode = code
        finishedAt = at
    }

    val open: Boolean get() = status == BacktestStatus.QUEUED || status == BacktestStatus.RUNNING
}
