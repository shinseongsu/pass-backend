package com.pass.broker.virtual.infrastructure

import com.pass.broker.virtual.application.DayEndCancel
import com.pass.broker.virtual.application.LedgerReconciler
import com.pass.core.Market
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 원장 대사 times (09 9장 "장 마감 30분 뒤"): 16:00 Seoul for KRX (close 15:30), 16:30 New York for US (close 16:00),
 * weekdays. In-process instead of Temporal: one SQL pass per account, nothing to resume. Manual run: admin API.
 */
@Component
class LedgerSchedule(private val reconciler: LedgerReconciler) {
    @Scheduled(cron = "\${pass.broker-virtual.ledger-check.domestic-cron:0 0 16 * * MON-FRI}", zone = "Asia/Seoul")
    fun domestic() { reconciler.run(Market.DOMESTIC) }

    @Scheduled(cron = "\${pass.broker-virtual.ledger-check.overseas-cron:0 30 16 * * MON-FRI}", zone = "America/New_York")
    fun overseas() { reconciler.run(Market.OVERSEAS) }

    /** Coins have no close (19-e 3-3): every day 00:30 Seoul. It takes the same locks as fills, so trading may go on. */
    @Scheduled(cron = "\${pass.broker-virtual.ledger-check.crypto-cron:0 30 0 * * *}", zone = "Asia/Seoul")
    fun crypto() { reconciler.run(Market.CRYPTO) }
}

/** 장 마감 미체결 정리 (P-10): every minute per market, so the cancel follows the close within a minute (DayEndCancel). */
@Component
class DayEndSchedule(private val dayEnd: DayEndCancel) {
    @Scheduled(fixedDelayString = "\${pass.broker-virtual.day-end.interval:60s}", initialDelayString = "\${pass.broker-virtual.day-end.interval:60s}")
    fun run() {
        Market.entries.filterNot { it.continuous }.forEach { dayEnd.run(it) }
    }
}
