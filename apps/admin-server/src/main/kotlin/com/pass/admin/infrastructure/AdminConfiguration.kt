package com.pass.admin.infrastructure

import com.pass.admin.application.AuditChainService
import com.pass.admin.application.AdminLog
import com.pass.admin.application.AdminProperties
import com.pass.admin.application.port.OperatorRoles
import com.pass.admin.domain.ReadPolicy
import java.time.Clock
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

@Configuration
@EnableScheduling
@EnableConfigurationProperties(AdminProperties::class)
class AdminConfiguration {
    @Bean
    fun clock(): Clock = Clock.systemUTC()

    /**
     * Every operator is `ADMIN` today (one role, 09 16장), so every read is allowed. When roles split, the gateway signs the
     * operator's roles (or admin asks auth) and only this bean changes (02 6.3.1).
     */
    @Bean
    fun operatorRoles(): OperatorRoles = OperatorRoles { setOf(ReadPolicy.ADMIN) }
}

/**
 * The audit chain check (02 9장): once when the server is ready and every day at 04:10 Seoul. An in-process schedule like
 * the other servers' jobs instead of a Temporal workflow (12단계, 02 9장 note). A failed read is logged and retried next day.
 */
@Component
class AuditChainJobs(private val chain: AuditChainService, private val log: AdminLog) {
    @EventListener(ApplicationReadyEvent::class)
    fun atStart() = runCheck()

    @Scheduled(cron = "0 10 4 * * *", zone = "Asia/Seoul")
    fun daily() = runCheck()

    private fun runCheck() {
        try { chain.check() } catch (failure: RuntimeException) {
            log.error("admin.audit.chain_check_failed", "failed", "errorClass" to failure.javaClass.simpleName)
        }
    }
}
