package com.pass.notification.infrastructure

import com.pass.notification.application.CleanupService
import com.pass.notification.application.NotificationLog
import com.pass.notification.application.NotificationService
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/**
 * 07 B9 일정 (`notification-retry` 1분, `notification-cleanup` 매일) as jobs inside the server, not Temporal: one server, each
 * run idempotent, nothing to resume — the same choice as trade and account (아키텍처 E-1).
 */
@Component
class NotificationJobs(
    private val service: NotificationService,
    private val cleanup: CleanupService,
    private val properties: NotificationProperties,
    private val log: NotificationLog,
) {
    @Scheduled(fixedDelayString = "\${pass.notification.retry-interval:60s}", initialDelayString = "\${pass.notification.retry-interval:60s}")
    fun retry() {
        try {
            val tried = service.retryDue(properties.retryBatch)
            if (tried > 0) log.info("notification.retry.done", "deliveries" to tried)
        } catch (failure: RuntimeException) {
            log.warn("notification.retry.failed", "errorClass" to failure.javaClass.simpleName)
        }
    }

    @Scheduled(cron = "\${pass.notification.cleanup-cron:0 15 5 * * *}", zone = "Asia/Seoul")
    fun cleanup() {
        try {
            cleanup.run(BATCH)
        } catch (failure: RuntimeException) {
            log.warn("notification.cleanup.failed", "errorClass" to failure.javaClass.simpleName)
        }
    }

    private companion object {
        const val BATCH = 1000
    }
}
