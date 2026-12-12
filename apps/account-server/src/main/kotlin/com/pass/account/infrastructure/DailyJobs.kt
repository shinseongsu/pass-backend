package com.pass.account.infrastructure

import com.pass.account.application.copy.CopyLog
import com.pass.account.application.daily.DayCloseService
import com.pass.account.application.daily.ProcessedEventCleaner
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 장 마감 run (03 9.2·9.3) checked every minute per market: it starts once the local time passes `eod-after` on a trading
 * day and `eod_run` makes it once a day. Checking every minute (not one cron moment) lets a server that was down at the
 * close, or an instrument that did not answer, catch up the same day.
 */
@Component
class DayCloseJob(private val service: DayCloseService, private val properties: AccountProperties, private val log: CopyLog) {
    @Scheduled(fixedDelayString = "\${pass.account.eod-check-interval:60s}", initialDelayString = "\${pass.account.eod-check-interval:60s}")
    fun run() = properties.eodAfter.forEach { (market, after) ->
        try {
            service.runIfDue(market, after, properties.reconcileBatch)
        } catch (failure: RuntimeException) {
            log.warn("account.eod.error", "market" to market, "errorClass" to failure.javaClass.simpleName)
        }
    }
}

/** `processed_event` 35일 정리 (03 9.2 사본 정리), daily at 04:30 Seoul — away from both markets' close runs. */
@Component
class ProcessedEventCleanupJob(private val cleaner: ProcessedEventCleaner, private val properties: AccountProperties, private val log: CopyLog) {
    @Scheduled(cron = "\${pass.account.cleanup-cron:0 30 4 * * *}", zone = "Asia/Seoul")
    fun run() {
        try {
            cleaner.run(properties.processedEventKeep, BATCH)
        } catch (failure: RuntimeException) {
            log.warn("account.cleanup.failed", "errorClass" to failure.javaClass.simpleName)
        }
    }

    private companion object {
        const val BATCH = 1000
    }
}

/** 가짜 사본 줄 정리 (결정 C3, 03 13-3 ⑤): every 30 minutes, old open copy lines asked about at broker-virtual one by one. */
@Component
class OrphanOrderJob(
    private val sweep: com.pass.account.application.copy.OrphanOrderSweep,
    private val properties: AccountProperties,
    private val log: CopyLog,
) {
    @Scheduled(fixedDelayString = "\${pass.account.orphan-interval:30m}", initialDelayString = "\${pass.account.orphan-interval:30m}")
    fun run() {
        try {
            sweep.run(properties.orphanAfter, properties.orphanBatch)
        } catch (failure: RuntimeException) {
            log.warn("account.copy.orphan-sweep-failed", "errorClass" to failure.javaClass.simpleName)
        }
    }
}
