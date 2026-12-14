package com.pass.strategy.infrastructure

import com.pass.strategy.application.StrategyLog
import com.pass.strategy.application.port.BacktestStore
import java.time.Clock
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component

/** 07 A15-5: runs live in this server's memory, so whatever was QUEUED or RUNNING when it stopped failed (`INTERRUPTED`). */
@Component
class BacktestJobs(private val store: BacktestStore, private val log: StrategyLog, private val clock: Clock) {
    @EventListener(ApplicationReadyEvent::class)
    fun interrupted() {
        val count = runCatching { store.failOpen("INTERRUPTED", clock.instant()) }
            .onFailure { log.warn("strategy.backtest.recovery-failed", "errorClass" to it.javaClass.simpleName) }.getOrNull() ?: return
        if (count > 0) log.warn("strategy.backtest.interrupted", "count" to count)
    }
}
