package com.pass.admin.application

import com.pass.admin.application.port.AuditStore
import com.pass.admin.domain.AuditChain
import io.micrometer.core.instrument.MeterRegistry
import java.util.concurrent.atomic.AtomicInteger
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class ChainCheck(val checked: Long, val brokenAt: Long?, val incomplete: Long = 0)

/**
 * 감사 해시 사슬 검사 (02 4.2 ③, 9장): every line from the first, in order, against its neighbour and the head row. A broken
 * chain is logged and shown by the gauge `pass_admin_audit_chain_broken` (1); actions go on (02 10장 "조작은 계속").
 */
@Service
class AuditChainService(private val store: AuditStore, private val log: AdminLog, private val clock: java.time.Clock, meters: MeterRegistry) {
    private val broken = AtomicInteger(0)
    private val incomplete = java.util.concurrent.atomic.AtomicLong(0)

    init {
        meters.gauge("pass_admin_audit_chain_broken", broken)
        meters.gauge("pass_admin_audit_incomplete", incomplete)
    }

    @Transactional(readOnly = true)
    fun check(): ChainCheck {
        var count = 0L
        var last = 0L to AuditChain.GENESIS
        val lines = store.inOrder().onEach { count++; last = it.id to it.rowHash }
        val brokenAt = AuditChain.firstBreak(lines) ?: store.head().takeIf { it != last }?.let { last.first + 1 }
        broken.set(if (brokenAt == null) 0 else 1)
        if (brokenAt == null) log.info("admin.audit.chain_checked", "ok", "checked" to count)
        else log.error("admin.audit.chain_broken", "failed", "checked" to count, "brokenAt" to brokenAt)
        // 아키텍처 Q-2: a request without its result after 10 minutes means the server stopped mid-action. Look at the target.
        val open = store.incomplete(clock.instant().minus(java.time.Duration.ofMinutes(10)))
        incomplete.set(open)
        if (open > 0) log.error("admin.audit.incomplete", "failed", "count" to open)
        return ChainCheck(count, brokenAt, open)
    }
}
