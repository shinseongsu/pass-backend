package com.pass.notification.application

import com.pass.notification.application.port.DeliveryStore
import java.time.Clock
import java.time.Duration

/** 07 B9 `notification-cleanup`: send records older than [keep] go (사용자 결정: 발송 기록 90일), in batches. */
class CleanupService(private val store: DeliveryStore, private val keep: Duration, private val clock: Clock, private val log: NotificationLog) {
    fun run(batch: Int): Int {
        val before = clock.instant().minus(keep)
        var total = 0
        while (true) {
            val removed = store.deleteOlderThan(before, batch)
            total += removed
            if (removed < batch) break
        }
        log.info("notification.cleanup.done", "deleted" to total)
        return total
    }
}
