package com.pass.risk.application

import com.pass.core.Market
import com.pass.risk.application.port.LimitAdminStore
import com.pass.risk.domain.LimitOverride
import com.pass.risk.domain.LimitOverrideRules
import com.pass.risk.domain.RiskLimits
import com.pass.support.logging.TraceIds
import java.math.BigDecimal
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

data class LimitTable(val defaults: Map<Market, RiskLimits>, val overrides: List<LimitOverride>, val keys: List<String>, val provisional: Boolean)

data class LimitChange(val scope: String, val key: String, val before: BigDecimal?, val after: BigDecimal?, val version: Long)

/**
 * Operators' limit changes (02 6.3, 05 6-9 표): only admin-server calls this (allow list), after the operator typed the OTP
 * again. One transaction: lock the (scope, key) row, write it, one `risk_limit_history` line. [value] null turns the
 * override off (the row stays, disabled), so the setting's default applies again. Checks read rows at their own commit.
 */
@Service
class LimitAdminService(private val store: LimitAdminStore, private val settings: RiskSettings, private val log: RiskLog) {
    @Transactional(readOnly = true)
    fun table(): LimitTable = LimitTable(settings.defaultLimits, store.all(), LimitOverrideRules.keys, settings.provisional)

    @Transactional
    fun change(scope: String, key: String, value: BigDecimal?, reason: String, operatorId: String?): LimitChange {
        if (operatorId.isNullOrBlank()) throw RiskRequestRefused(400, "OPERATOR_REQUIRED")
        if (reason.isBlank() || reason.length > MAX_REASON) throw RiskRequestRefused(400, "REASON_REQUIRED")
        if (!LimitOverrideRules.validScope(scope)) throw RiskRequestRefused(400, "LIMIT_SCOPE_INVALID")
        LimitOverrideRules.refusal(key, value)?.let { throw RiskRequestRefused(400, it) }
        val current = store.lock(scope, key)
        val before = current?.takeIf { it.enabled }?.value
        if (value == null && current == null) return LimitChange(scope, key, null, null, 0)
        store.write(scope, key, value ?: current!!.value, enabled = value != null)
        store.history(scope, key, before, value, operatorId, reason, TraceIds.current())
        val version = (current?.version ?: -1) + 1
        log.warn("risk.limit.changed", "scope" to scope, "limitKey" to key, "before" to before?.toPlainString(),
            "after" to value?.toPlainString(), "operatorId" to operatorId, "version" to version)
        return LimitChange(scope, key, before, value, version)
    }

    private companion object {
        const val MAX_REASON = 200
    }
}
